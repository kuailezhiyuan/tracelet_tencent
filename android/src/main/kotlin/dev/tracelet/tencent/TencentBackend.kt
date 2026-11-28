package dev.tracelet.tencent

import android.content.Context
import android.location.Location
import android.os.Looper
import android.util.Log
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationPriority
import com.tencent.map.geolocation.TencentLocation
import com.tencent.map.geolocation.TencentLocationListener
import com.tencent.map.geolocation.TencentLocationManager
import com.tencent.map.geolocation.TencentLocationManagerOptions
import com.tencent.map.geolocation.TencentLocationRequest
import java.util.IdentityHashMap

internal data class Acquisition(val priority: Int, val intervalMillis: Long) {
    val gpsOnly get() = priority == TraceletLocationPriority.PRIORITY_HIGH_ACCURACY
}

internal interface TencentBackend {
    val initialized: Boolean
    val lockedKey: String?
    fun initialize(apiKey: String)
    fun start(request: Acquisition, listener: Listener)
    fun changeCallbackInterval(intervalMillis: Long)
    fun single(request: Acquisition, listener: Listener)
    fun stop(listener: Listener)
    fun lastLocation(): Location?

    interface Listener {
        fun onLocation(location: Location)
        fun onError(error: Exception)
        fun onAvailability(available: Boolean)
        fun onGpsStatus(available: Boolean) {}
    }
}

internal class NativeTencentBackend(private val context: Context) : TencentBackend {
    private var manager: TencentLocationManager? = null
    private val listeners = IdentityHashMap<TencentBackend.Listener, TencentLocationListener>()
    override var lockedKey: String? = null
        private set
    override val initialized get() = manager != null

    override fun initialize(apiKey: String) {
        check(lockedKey == null || lockedKey == apiKey) {
            "Changing the Tencent SDK key after initialization requires an app process restart"
        }
        TencentLocationManager.setUserAgreePrivacy(true)
        if (manager != null) {
            check(manager!!.coordinateType == TencentLocationManager.COORDINATE_TYPE_WGS84) {
                "Another SDK consumer changed Tencent coordinates away from WGS84"
            }
            return
        }
        check(TencentLocationManagerOptions.setKey(apiKey)) { "Tencent rejected the SDK key configuration" }
        lockedKey = apiKey
        val instance = TencentLocationManager.getInstance(context)
        if (instance.coordinateType != TencentLocationManager.COORDINATE_TYPE_WGS84) {
            instance.coordinateType = TencentLocationManager.COORDINATE_TYPE_WGS84
        }
        check(instance.coordinateType == TencentLocationManager.COORDINATE_TYPE_WGS84) {
            "Could not select WGS84 coordinates in Tencent SDK"
        }
        manager = instance
    }

    override fun start(request: Acquisition, listener: TencentBackend.Listener) {
        register(request, listener, single = false)
    }

    override fun changeCallbackInterval(intervalMillis: Long) {
        checkNotNull(manager).changeCallbackInterval(intervalMillis)
    }

    override fun single(request: Acquisition, listener: TencentBackend.Listener) {
        register(request, listener, single = true)
    }

    private fun register(request: Acquisition, listener: TencentBackend.Listener, single: Boolean) {
        val sdk = checkNotNull(manager) { "Tencent SDK has not been initialized" }
        // Detect another component changing the SDK's process-wide coordinate mode.
        check(sdk.coordinateType == TencentLocationManager.COORDINATE_TYPE_WGS84) {
            "Another SDK consumer changed Tencent coordinates away from WGS84"
        }
        val existing = listeners[listener]
        val native = existing ?: createListener(listener)
        // Tencent 7.6.1.9 appends even the same listener on re-registration;
        // removeUpdates removes only one entry. Unregister before replacing
        // the request so a later stop can fully release acquisition.
        // If removal fails, retain the mapping and do not add another entry.
        if (existing != null) stop(listener)
        listeners[listener] = native
        try {
            val ret = if (single) {
                sdk.requestSingleFreshLocation(toRequest(request), native, Looper.getMainLooper())
            } else {
                sdk.requestLocationUpdates(toRequest(request), native, Looper.getMainLooper())
            }
            if (ret != 0) {
                if (ret == 1) throw SecurityException("Tencent location request denied (native code 1)")
                throw IllegalStateException("Tencent location registration failed (native code " + ret + ")")
            }
        } catch (error: Exception) {
            // Replacements are new registrations too. Clean up any partial
            // registration before the client attempts to restore its old request.
            try {
                sdk.removeUpdates(native)
                listeners.remove(listener)
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
                Log.e(TAG, "Could not clean up failed Tencent listener registration", cleanupError)
            }
            throw error
        }
    }

    private fun toRequest(request: Acquisition): TencentLocationRequest =
        TencentLocationRequest.create()
            .setRequestLevel(TencentLocationRequest.REQUEST_LEVEL_GEO)
            .setInterval(request.intervalMillis)
            .setLocMode(if (request.gpsOnly) TencentLocationRequest.ONLY_GPS_MODE
                else TencentLocationRequest.HIGH_ACCURACY_MODE)
            .setAllowBLE(false)
            .setAllowCache(false)
            .setGpsFirst(false)
            .setLocFirstTimeOut(SINGLE_TIMEOUT_MS)

    override fun stop(listener: TencentBackend.Listener) {
        val native = listeners[listener] ?: return
        checkNotNull(manager).removeUpdates(native)
        listeners.remove(listener)
    }

    override fun lastLocation(): Location? =
        manager?.lastKnownLocation?.let(TencentLocationMapper::toAndroid)

    private fun createListener(listener: TencentBackend.Listener) = object : TencentLocationListener {
        override fun onLocationChanged(fix: TencentLocation?, error: Int, reason: String?) {
            if (error != TencentLocation.ERROR_OK || fix == null) {
                listener.onError(IllegalStateException(
                    "Tencent location failed: code=" + error + ", reason=" + reason,
                ))
                return
            }
            val location = try {
                TencentLocationMapper.toAndroid(fix)
            } catch (error: Exception) {
                Log.e(TAG, "Could not convert Tencent location callback", error)
                listener.onError(error)
                return
            }
            listener.onLocation(location)
        }

        override fun onStatusUpdate(name: String?, status: Int, description: String?) {
            when {
                status == TencentLocationListener.STATUS_GPS_AVAILABLE ||
                    (name == TencentLocationListener.GPS && status == TencentLocationListener.STATUS_ENABLED) ->
                    listener.onGpsStatus(true)
                status == TencentLocationListener.STATUS_GPS_UNAVAILABLE ||
                    (name == TencentLocationListener.GPS && status == TencentLocationListener.STATUS_DISABLED) ->
                    listener.onGpsStatus(false)
            }
            if (status == TencentLocationListener.STATUS_LOCATION_SWITCH_OFF ||
                status == TencentLocationListener.STATUS_DENIED) {
                Log.w(TAG, "Tencent location unavailable: name=" + name +
                    ", status=" + status + ", description=" + description)
                listener.onAvailability(false)
            }
        }
    }

    companion object {
        const val SINGLE_TIMEOUT_MS = 15_000L
        private const val TAG = "TraceletTencent"
    }
}
