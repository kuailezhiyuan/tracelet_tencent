package dev.tracelet.tencent

import android.location.Location
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationCallback

internal class MemoryStore : ConfigurationStore {
    var configuration = Configuration()
    var failSave = false
    var failLoad = false
    override fun load(): Configuration {
        check(!failLoad) { "Could not read preferences" }
        return configuration
    }
    override fun save(configuration: Configuration) {
        check(!failSave) { "Persistence failed" }
        this.configuration = configuration
    }
}

internal class FakeBackend : TencentBackend {
    override var initialized = false
    override var lockedKey: String? = null
    var initializationCount = 0
    val starts = mutableListOf<Acquisition>()
    val intervalChanges = mutableListOf<Long>()
    val stops = mutableListOf<TencentBackend.Listener>()
    val singleListeners = mutableListOf<TencentBackend.Listener>()
    var continuous: TencentBackend.Listener? = null
    var failStart = false
    var failSingle = false
    var failStop = false
    var cached: Location? = null

    override fun initialize(apiKey: String) {
        initialized = true
        lockedKey = apiKey
        initializationCount++
    }
    override fun start(request: Acquisition, listener: TencentBackend.Listener) {
        if (failStart) {
            failStart = false
            throw IllegalStateException("Registration rejected")
        }
        starts.add(request)
        continuous = listener
    }
    override fun changeCallbackInterval(intervalMillis: Long) {
        intervalChanges.add(intervalMillis)
    }
    override fun single(request: Acquisition, listener: TencentBackend.Listener) {
        check(!failSingle) { "Single registration rejected" }
        singleListeners.add(listener)
    }
    override fun stop(listener: TencentBackend.Listener) {
        check(!failStop) { "Unregister failed" }
        stops.add(listener)
    }
    override fun lastLocation() = cached
}

internal class RecordingCallback : TraceletLocationCallback {
    val locations = mutableListOf<Location>()
    val availability = mutableListOf<Boolean>()
    override fun onLocationResult(locations: List<Location>) { this.locations.addAll(locations) }
    override fun onLocationAvailability(isLocationAvailable: Boolean) { availability.add(isLocationAvailable) }
}

internal fun fix(elapsedMs: Long = 1_000L, latitude: Double = 30.0): Location =
    Location("gps").apply {
        this.latitude = latitude
        longitude = 120.0
        accuracy = 5f
        time = 1_700_000_000_000L + elapsedMs
        elapsedRealtimeNanos = elapsedMs * 1_000_000L
    }
