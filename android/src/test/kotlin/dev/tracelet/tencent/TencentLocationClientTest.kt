package dev.tracelet.tencent

import android.location.Location
import android.os.Looper
import com.ikolvi.tracelet.sdk.wrapper.TraceletCancellationTokenSource
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationRequest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class TencentLocationClientTest {
    private lateinit var store: MemoryStore
    private lateinit var backend: FakeBackend
    private lateinit var client: TencentLocationClient

    @Before fun setUp() {
        store = MemoryStore()
        backend = FakeBackend()
        client = TencentLocationClient(store, backend)
        client.configure("test-key")
    }

    private fun request(
        callback: RecordingCallback,
        priority: Int = 100,
        interval: Long = 1_000L,
        distance: Float = 0f,
    ) = client.requestLocationUpdates(
        TraceletLocationRequest(priority, interval, distance, interval),
        callback, Looper.getMainLooper(),
    )

    private fun drain() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun configurationDefersSdkInitializationAndSurvivesAnotherClient() {
        assertFalse(backend.initialized)
        val recovered = TencentLocationClient(store, backend)
        assertEquals(true, recovered.status(true)["configured"])
        request(RecordingCallback())
        assertTrue(backend.initialized)
        assertEquals("test-key", backend.lockedKey)
    }

    @Test fun missingKeyOrUnreadableConfigurationNeverTouchesSdk() {
        store.configuration = Configuration(null)
        assertThrows(IllegalStateException::class.java) { request(RecordingCallback()) }
        assertEquals(0, backend.initializationCount)
        store.failLoad = true
        assertThrows(IllegalStateException::class.java) { request(RecordingCallback()) }
        assertEquals(0, backend.initializationCount)
    }

    @Test fun failedPersistenceDoesNotChangeKeyOrInitializeSdk() {
        store.failSave = true
        assertThrows(IllegalStateException::class.java) { client.configure("other") }
        assertEquals("test-key", store.configuration.apiKey)
        assertFalse(backend.initialized)
    }

    @Test fun cachedReadFailureIsDeliveredToTheCaller() {
        store.failLoad = true
        var failure: Exception? = null
        client.getLastLocation({ fail("Failed cache read delivered a location") }, { failure = it })
        drain()
        assertEquals("Could not read preferences", failure!!.message)
        assertEquals(0, backend.initializationCount)
    }

    @Test fun sdkErrorsAreReportedAndTheStreamCanRecover() {
        val callback = RecordingCallback()
        request(callback)
        backend.continuous!!.onError(IllegalStateException("Network unavailable"))
        drain()
        assertEquals(listOf(true, false), callback.availability)
        backend.continuous!!.onLocation(fix())
        drain()
        assertEquals(listOf(true, false, true), callback.availability)
        assertEquals(1, callback.locations.size)
    }

    @Test fun clientsShareOneContinuousRequestAndRemovingOnePreservesTheOther() {
        val recording = RecordingCallback()
        val watcher = RecordingCallback()
        request(recording)
        request(watcher, priority = 104, interval = 10_000L)
        assertEquals(listOf(Acquisition(100, 1_000L)), backend.starts)
        client.removeLocationUpdates(recording)
        assertEquals(Acquisition(104, 10_000L), backend.starts.last())
        backend.continuous!!.onLocation(fix())
        drain()
        assertTrue(recording.locations.isEmpty())
        assertEquals(1, watcher.locations.size)
        client.removeLocationUpdates(watcher)
        assertEquals(1, backend.stops.size)
    }

    @Test fun changingIntervalWithinFusionDoesNotReplaceTheNativeRequest() {
        val callback = RecordingCallback()
        request(callback, priority = 102)
        request(callback, priority = 104, interval = 10_000)
        assertEquals(listOf(Acquisition(102, 1_000)), backend.starts)
        assertEquals(listOf(10_000L), backend.intervalChanges)
        client.removeLocationUpdates(callback)
        assertEquals(1, backend.stops.size)
    }

    @Test fun gpsRecoveryReachesTraceletEvenWhenLocationIsAlreadyAvailable() {
        val callback = RecordingCallback()
        request(callback, priority = 104)
        backend.continuous!!.onGpsStatus(true)
        drain()
        assertEquals(listOf(true, true), callback.availability)
    }

    @Test fun allSubscribersReceiveSdkFixesWithoutTimeOrDistanceFiltering() {
        val fast = RecordingCallback()
        val slow = RecordingCallback()
        request(fast)
        request(slow, interval = 5_000L, distance = 10f)
        listOf(fix(1_000), fix(2_000, 30.001), fix(6_000, 30.002)).forEach {
            backend.continuous!!.onLocation(it)
        }
        drain()
        assertEquals(3, fast.locations.size)
        assertEquals(3, slow.locations.size)
    }

    @Test fun replacingCallbackPreservesAlreadyQueuedDeliveryAndRetainsOneSubscription() {
        val callback = RecordingCallback()
        request(callback)
        backend.continuous!!.onLocation(fix())
        request(callback, priority = 104, interval = 10_000)
        drain()
        assertEquals(1, callback.locations.size)
        assertEquals(1, client.status(true)["continuousSubscriptions"])
        backend.continuous!!.onLocation(fix(11_000))
        drain()
        assertEquals(2, callback.locations.size)
        backend.continuous!!.onLocation(fix(21_000))
        client.removeLocationUpdates(callback)
        drain()
        assertEquals(2, callback.locations.size)
    }

    @Test fun failedReplacementRestoresThePreviousSubscription() {
        val callback = RecordingCallback()
        request(callback)
        backend.failStart = true
        assertThrows(IllegalStateException::class.java) { request(callback, priority = 104) }
        assertEquals(Acquisition(100, 1_000), backend.starts.last())
        backend.continuous!!.onLocation(fix())
        drain()
        assertEquals(1, callback.locations.size)
    }

    @Test fun removalDropsLateAndQueuedCallbacks() {
        val callback = RecordingCallback()
        request(callback)
        val native = backend.continuous!!
        native.onLocation(fix())
        client.removeLocationUpdates(callback)
        native.onLocation(fix(2_000))
        drain()
        assertTrue(callback.locations.isEmpty())
    }

    @Test fun singleUsesAnIndependentListenerAndCannotStopRecording() {
        val callback = RecordingCallback()
        request(callback)
        val results = mutableListOf<Location?>()
        client.getCurrentLocation(100, null) { results.add(it) }
        val single = backend.singleListeners.single()
        assertNotSame(backend.continuous, single)
        single.onLocation(fix())
        backend.continuous!!.onLocation(fix(2_000))
        drain()
        assertEquals(1, results.size)
        assertEquals(1, callback.locations.size)
        assertEquals(listOf(single), backend.stops)
        assertEquals(0, client.status(true)["singleRequests"])
    }

    @Test fun cancelingOneSingleDoesNotCancelAnotherOrDeliverLateResults() {
        val token = TraceletCancellationTokenSource()
        val canceled = mutableListOf<Location?>()
        val other = mutableListOf<Location?>()
        client.getCurrentLocation(100, token.token) { canceled.add(it) }
        client.getCurrentLocation(100, null) { other.add(it) }
        token.cancel()
        drain()
        backend.singleListeners[0].onLocation(fix())
        backend.singleListeners[1].onLocation(fix())
        drain()
        assertTrue(canceled.isEmpty())
        assertEquals(1, other.size)
        assertEquals(0, client.status(true)["singleRequests"])
    }

    @Test fun alreadyCanceledSingleNeverTouchesSdk() {
        val token = TraceletCancellationTokenSource()
        token.cancel()
        client.getCurrentLocation(100, token.token) { fail("Canceled request delivered") }
        assertEquals(0, backend.initializationCount)
        assertTrue(backend.singleListeners.isEmpty())
    }

    @Test fun singleWaitsForSdkResultWithoutAnAdapterTimeout() {
        val results = mutableListOf<Location?>()
        client.getCurrentLocation(100, null) { results.add(it) }
        backend.singleListeners.single().onAvailability(false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        assertTrue(results.isEmpty())
        assertTrue(backend.stops.isEmpty())
        backend.singleListeners.single().onLocation(fix())
        backend.singleListeners.single().onLocation(fix(2_000))
        drain()
        assertEquals(1, results.size)
        assertNotNull(results.single())
        assertEquals(1, backend.stops.size)
    }

    @Test fun sdkSingleErrorCompletesExactlyOnceAndCleansUp() {
        val results = mutableListOf<Location?>()
        client.getCurrentLocation(100, null) { results.add(it) }
        backend.singleListeners.single().onError(IllegalStateException("SDK timeout"))
        backend.singleListeners.single().onLocation(fix())
        drain()
        assertEquals(listOf<Location?>(null), results)
        assertEquals(1, backend.stops.size)
    }

    @Test fun jitterDuplicateAndOutOfOrderFixesAreLeftToTracelet() {
        for (interval in listOf(1_000L, 10_000L)) {
            val callback = RecordingCallback()
            request(callback, interval = interval, distance = 100f)
            val times = listOf(1_000L, 1_000L + interval - 1, 1_000L + interval,
                1_000L + interval, 999L)
            times.forEach { backend.continuous!!.onLocation(fix(it)) }
            drain()
            assertEquals(times.size, callback.locations.size)
            client.removeLocationUpdates(callback)
        }
    }

    @Test fun failedSingleRegistrationLeavesNoPendingRequest() {
        backend.failSingle = true
        assertThrows(IllegalStateException::class.java) {
            client.getCurrentLocation(100, null) { fail("Failed request delivered") }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        assertEquals(0, client.status(true)["singleRequests"])
    }

    @Test fun sdkKeyCannotChangeAfterInitialization() {
        request(RecordingCallback())
        assertThrows(IllegalStateException::class.java) { client.configure("different") }
        assertEquals("test-key", store.configuration.apiKey)
    }

    @Test fun unsupportedPassiveRequestsAreExplicitlyRejected() {
        assertThrows(IllegalArgumentException::class.java) { request(RecordingCallback(), priority = 105) }
        assertEquals(0, backend.initializationCount)
    }

    @Test fun missingSpeedAndOriginalTimestampSurviveCachedRead() {
        backend.cached = fix().apply { removeSpeed() }
        var result: Location? = null
        client.getLastLocation({ result = it }, { throw AssertionError(it) })
        drain()
        assertEquals(backend.cached!!.time, result!!.time)
        assertFalse(result!!.hasSpeed())
        assertNotSame(backend.cached, result)
    }

    @Test fun unregisterFailureIsVisibleAndASecondRemovalRetries() {
        val callback = RecordingCallback()
        request(callback)
        backend.failStop = true
        assertThrows(IllegalStateException::class.java) { client.removeLocationUpdates(callback) }
        backend.failStop = false
        client.removeLocationUpdates(callback)
        assertEquals(1, backend.stops.size)
    }
}
