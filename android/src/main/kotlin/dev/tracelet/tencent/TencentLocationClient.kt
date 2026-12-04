package dev.tracelet.tencent

import android.location.Location
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ikolvi.tracelet.sdk.wrapper.StationaryLocationIntervalProvider
import com.ikolvi.tracelet.sdk.wrapper.TraceletCancellationToken
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationCallback
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationClient
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationPriority
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationRequest
import java.util.IdentityHashMap

/**
 * A process-wide broker. Tencent owns one continuous SDK request; each Tracelet
 * callback retains its own lifecycle and cancellation. Fixes are forwarded without
 * adapter-level filtering; Tracelet owns recording policy.
 * All mutable state and SDK calls are confined to the Android main thread.
 */
internal class TencentLocationClient(
    private val store: ConfigurationStore,
    private val backend: TencentBackend,
    private val main: MainThread = MainThread(),
) : TraceletLocationClient, StationaryLocationIntervalProvider {
    override val stationaryContinuousIntervalMillis: Long get() = 10_000L

    private val subscriptions = IdentityHashMap<TraceletLocationCallback, Subscription>()
    private val singles = mutableSetOf<Single>()
    private var activeRequest: Acquisition? = null

    private val continuous = object : TencentBackend.Listener {
        override fun onLocation(location: Location) {
            // removeUpdates can leave callbacks queued in the SDK.
            if (activeRequest == null) return
            subscriptions.values.toList().forEach { subscription ->
                subscription.availability(true)
                subscription.accept(location)
            }
        }

        override fun onError(error: Exception) {
            Log.e(TAG, "Tencent continuous location failed", error)
            subscriptions.values.toList().forEach { it.availability(false) }
        }

        override fun onAvailability(available: Boolean) {
            subscriptions.values.toList().forEach { it.availability(available) }
        }

        override fun onGpsStatus(available: Boolean) {
            // Tracelet rechecks the system GPS setting even when fixes are still available.
            subscriptions.values.toList().forEach { it.availability(available, force = true) }
        }
    }

    fun configure(apiKey: String) = main.call {
        require(apiKey.isNotBlank()) { "Tencent Android API key must not be empty" }
        check(backend.lockedKey == null || backend.lockedKey == apiKey) {
            "Changing the Tencent SDK key after initialization requires an app process restart"
        }
        store.save(Configuration(apiKey))
    }

    fun status(registered: Boolean): Map<String, Any> = main.call {
        val configuration = store.load()
        mapOf(
            "registered" to registered,
            "configured" to !configuration.apiKey.isNullOrBlank(),
            "initialized" to backend.initialized,
            "continuousSubscriptions" to subscriptions.size,
            "singleRequests" to singles.size,
        )
    }

    private fun ensureInitialized() {
        val configuration = store.load()
        val key = configuration.apiKey
        check(!key.isNullOrBlank()) { "Call TraceletTencent.configure() with an Android API key before locating" }
        backend.initialize(key)
    }

    override fun requestLocationUpdates(
        request: TraceletLocationRequest,
        callback: TraceletLocationCallback,
        looper: Looper,
    ) = main.call {
        validatePriority(request.priority)
        ensureInitialized()
        if (request.maxUpdateDelayMillis > 0) {
            Log.w(TAG, "Tencent does not support Tracelet batching; delivering fixes without batching")
        }
        val previous = subscriptions[callback]
        // Keep the subscription alive across configuration changes so fixes
        // already queued for this callback are still delivered.
        val previousRequest = previous?.request
        val replacement = previous ?: Subscription(request, callback, Handler(looper))
        replacement.request = request
        subscriptions[callback] = replacement
        try {
            reconcile()
        } catch (error: Exception) {
            if (previous == null) {
                subscriptions.remove(callback)
            } else {
                previousRequest?.let { previous.request = it }
            }
            try {
                reconcile(force = true)
            } catch (rollbackError: Exception) {
                error.addSuppressed(rollbackError)
                Log.e(TAG, "Could not restore Tencent subscription after failed replacement", rollbackError)
            }
            throw error
        }
        if (previous != null) replacement.handler = Handler(looper)
        replacement.active = true
        replacement.availability(true)
    }

    override fun removeLocationUpdates(callback: TraceletLocationCallback) = main.call {
        subscriptions.remove(callback)?.active = false
        // Retry a previous failed unregister even when the callback is gone.
        reconcile()
    }

    private fun reconcile(force: Boolean = false) {
        val wanted = subscriptions.values.map { it.request }
        if (wanted.isEmpty()) {
            if (activeRequest != null || force) backend.stop(continuous)
            activeRequest = null
            return
        }
        val next = Acquisition(
            wanted.minOf { it.priority },
            wanted.minOf { it.intervalMillis },
        )
        val current = activeRequest
        if (force || current?.gpsOnly != next.gpsOnly) {
            backend.start(next, continuous)
        } else if (current.intervalMillis != next.intervalMillis) {
            backend.changeCallbackInterval(next.intervalMillis)
        }
        activeRequest = next
    }

    override fun getCurrentLocation(
        priority: Int,
        cancellationToken: TraceletCancellationToken?,
        onSuccess: (Location?) -> Unit,
    ) = main.call {
        validatePriority(priority)
        if (cancellationToken?.isCancelled == true) return@call
        ensureInitialized()
        val single = Single(cancellationToken, onSuccess)
        singles.add(single)
        cancellationToken?.onCanceled {
            val posted = main.handler.post { finish(single, null, canceled = true) }
            if (!posted) Log.e(TAG, "Could not dispatch Tencent single-request cancellation",
                IllegalStateException("Main looper rejected cancellation"))
        }
        if (cancellationToken?.isCancelled == true) {
            finish(single, null, canceled = true)
            return@call
        }
        try {
            backend.single(priority, single.listener)
        } catch (error: Exception) {
            single.completed = true
            singles.remove(single)
            throw error
        }
    }

    override fun getLastLocation(onSuccess: (Location?) -> Unit, onFailure: (Exception) -> Unit) {
        // Match the SDK's main-thread asynchronous callback contract without
        // holding a worker thread while its result callback executes.
        check(main.handler.post {
            val location = try {
                ensureInitialized()
                backend.lastLocation()
            } catch (error: Exception) {
                Log.e(TAG, "Could not retrieve Tencent cached location", error)
                onFailure(error)
                return@post
            }
            onSuccess(location?.let(::Location))
        }) { "Could not dispatch Tencent cached-location request" }
    }

    private fun finish(single: Single, location: Location?, canceled: Boolean = false) {
        if (single.completed) return
        single.completed = true
        singles.remove(single)
        try {
            backend.stop(single.listener)
        } catch (error: Exception) {
            Log.e(TAG, "Could not unregister Tencent single-location listener; retrying once", error)
            val posted = main.handler.postDelayed({
                try {
                    backend.stop(single.listener)
                } catch (retryError: Exception) {
                    Log.e(TAG, "Retry of Tencent single-location listener cleanup failed", retryError)
                }
            }, 1_000L)
            if (!posted) Log.e(TAG, "Could not schedule Tencent single-listener cleanup retry", error)
        }
        if (!canceled) {
            val result = location?.let(::Location)
            check(main.handler.post {
                if (single.token?.isCancelled != true) single.onSuccess(result)
            }) { "Could not deliver Tencent single-location result" }
        }
    }

    private inner class Subscription(
        var request: TraceletLocationRequest,
        val callback: TraceletLocationCallback,
        var handler: Handler,
    ) {
        @Volatile var active = false
        private var lastAvailability: Boolean? = null

        fun availability(available: Boolean, force: Boolean = false) {
            if (!active || (!force && lastAvailability == available)) return
            lastAvailability = available
            check(handler.post {
                if (active) callback.onLocationAvailability(available)
            }) { "Tracelet callback looper rejected Tencent availability" }
        }

        fun accept(location: Location) {
            if (!active) return
            val result = Location(location)
            check(handler.post {
                if (active) callback.onLocationResult(listOf(result))
            }) { "Tracelet callback looper rejected Tencent position" }
        }
    }

    private inner class Single(
        val token: TraceletCancellationToken?,
        val onSuccess: (Location?) -> Unit,
    ) {
        var completed = false
        val listener = object : TencentBackend.Listener {
            override fun onLocation(location: Location) { finish(this@Single, location) }
            override fun onError(error: Exception) {
                Log.e(TAG, "Tencent single-location request failed", error)
                finish(this@Single, null)
            }
            // Availability is advisory. Only an SDK result/error or explicit
            // cancellation completes the request.
            override fun onAvailability(available: Boolean) = Unit
        }
    }

    private fun validatePriority(priority: Int) {
        require(priority in SUPPORTED_PRIORITIES) {
            "Tencent supports high, balanced and low accuracy; passive requests are not supported"
        }
    }

    companion object {
        private const val TAG = "TraceletTencent"
        private val SUPPORTED_PRIORITIES = setOf(
            TraceletLocationPriority.PRIORITY_HIGH_ACCURACY,
            TraceletLocationPriority.PRIORITY_BALANCED_POWER_ACCURACY,
            TraceletLocationPriority.PRIORITY_LOW_POWER,
        )
    }
}
