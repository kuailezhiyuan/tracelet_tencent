package dev.tracelet.tencent

import android.os.Looper
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationRequest
import com.tencent.map.geolocation.TencentLocationListener
import com.tencent.map.geolocation.TencentLocationManager
import com.tencent.map.geolocation.TencentLocationManagerOptions
import com.tencent.map.geolocation.TencentLocationRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*
import org.mockito.Mockito.`when` as whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class NativeTencentBackendTest {
    private fun withSdk(test: (NativeTencentBackend, TencentLocationManager, MutableList<String>) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val sdk = mock(TencentLocationManager::class.java)
        val calls = mutableListOf<String>()
        mockStatic(TencentLocationManager::class.java).use { managers ->
            mockStatic(TencentLocationManagerOptions::class.java).use { options ->
                managers.`when`<Void> {
                    TencentLocationManager.setUserAgreePrivacy(anyBoolean())
                }.thenAnswer {
                    calls.add("privacy:" + it.getArgument<Boolean>(0))
                    null
                }
                options.`when`<Boolean> {
                    TencentLocationManagerOptions.setKey("test-key")
                }.thenAnswer {
                    calls.add("key")
                    true
                }
                managers.`when`<TencentLocationManager> {
                    TencentLocationManager.getInstance(context)
                }.thenAnswer {
                    calls.add("manager")
                    sdk
                }
                test(NativeTencentBackend(context), sdk, calls)
            }
        }
    }

    @Test fun agreementIsAlwaysTrueAndTheKeyIsAppliedBeforeManagerCreation() = withSdk { backend, _, calls ->
        assertFalse(backend.initialized)
        backend.initialize("test-key")
        assertEquals(listOf("privacy:true", "key", "manager"), calls)
        assertTrue(backend.initialized)
        backend.initialize("test-key")
        assertEquals(listOf("privacy:true", "key", "manager", "privacy:true"), calls)
        assertThrows(IllegalStateException::class.java) { backend.initialize("different") }
    }

    @Test fun initializationSelectsWgs84BeforeRegisteringRequests() = withSdk { backend, sdk, _ ->
        var coordinates = TencentLocationManager.COORDINATE_TYPE_GCJ02
        whenever(sdk.coordinateType).thenAnswer { coordinates }
        doAnswer {
            coordinates = it.getArgument(0)
            null
        }.`when`(sdk).setCoordinateType(anyInt())
        backend.initialize("test-key")
        assertEquals(TencentLocationManager.COORDINATE_TYPE_WGS84, coordinates)
    }

    @Test fun continuousAndSingleUseDifferentNativeListenersAndCorrectModes() = withSdk { backend, sdk, _ ->
        backend.initialize("test-key")
        val continuous = mock(TencentBackend.Listener::class.java)
        val single = mock(TencentBackend.Listener::class.java)
        backend.start(Acquisition(100, 1_000), continuous)
        backend.single(104, single)
        val continuousRequest = ArgumentCaptor.forClass(TencentLocationRequest::class.java)
        val singleRequest = ArgumentCaptor.forClass(TencentLocationRequest::class.java)
        val continuousListener = ArgumentCaptor.forClass(TencentLocationListener::class.java)
        val singleListener = ArgumentCaptor.forClass(TencentLocationListener::class.java)
        verify(sdk).requestLocationUpdates(continuousRequest.capture(), continuousListener.capture(), eq(Looper.getMainLooper()))
        verify(sdk).requestSingleFreshLocation(singleRequest.capture(), singleListener.capture(), eq(Looper.getMainLooper()))
        assertNotSame(continuousListener.value, singleListener.value)
        assertEquals(TencentLocationRequest.ONLY_GPS_MODE, continuousRequest.value.locMode)
        assertFalse(continuousRequest.value.isGpsFirst)
        assertTrue(continuousRequest.value.isAllowGPS)
        assertEquals(TencentLocationRequest.HIGH_ACCURACY_MODE, singleRequest.value.locMode)
        assertTrue(singleRequest.value.isAllowGPS)
        assertFalse(singleRequest.value.isGpsFirst)
        assertFalse(singleRequest.value.isAllowCache)
        // Single requests have no caller-supplied cadence; keep the SDK default.
        assertEquals(TencentLocationRequest.create().interval, singleRequest.value.interval)
        assertEquals(1_000L, continuousRequest.value.interval)
        continuousListener.value.onStatusUpdate(TencentLocationListener.GPS, TencentLocationListener.STATUS_GPS_AVAILABLE, null)
        continuousListener.value.onStatusUpdate(TencentLocationListener.GPS, TencentLocationListener.STATUS_GPS_UNAVAILABLE, null)
        verify(continuous).onGpsStatus(true)
        verify(continuous).onGpsStatus(false)
        backend.stop(single)
        verify(sdk).removeUpdates(singleListener.value)
        verify(sdk, never()).removeUpdates(continuousListener.value)
    }

    // Tencent 7.6.1.9 appends registrations (including duplicate listeners),
    // and removeUpdates removes only the first matching entry.
    private class SdkRegistrations(sdk: TencentLocationManager) {
        val continuous = mutableListOf<Pair<TencentLocationRequest, TencentLocationListener>>()
        val singles = mutableListOf<TencentLocationListener>()
        var failNextStart = false
        var failNextStop = false

        init {
            whenever(sdk.requestLocationUpdates(any(TencentLocationRequest::class.java),
                any(TencentLocationListener::class.java), any(Looper::class.java))).thenAnswer {
                continuous.add(it.getArgument<TencentLocationRequest>(0) to it.getArgument(1))
                if (failNextStart) {
                    failNextStart = false
                    2
                } else 0
            }
            whenever(sdk.requestSingleFreshLocation(any(TencentLocationRequest::class.java),
                any(TencentLocationListener::class.java), any(Looper::class.java))).thenAnswer {
                singles.add(it.getArgument(1))
                0
            }
            doAnswer {
                if (failNextStop) {
                    failNextStop = false
                    throw IllegalStateException("Unregister failed")
                }
                val listener = it.getArgument<TencentLocationListener>(0)
                val index = continuous.indexOfFirst { entry -> entry.second === listener }
                if (index >= 0) continuous.removeAt(index)
                singles.remove(listener)
                null
            }.`when`(sdk).removeUpdates(any(TencentLocationListener::class.java))
        }
    }

    @Test fun changingCadenceAndPriorityLeavesNoNativeListenerAfterStop() = withSdk { backend, sdk, _ ->
        val registrations = SdkRegistrations(sdk)
        val client = TencentLocationClient(MemoryStore(), backend)
        client.configure("test-key")
        val recording = RecordingCallback()
        val watcher = RecordingCallback()
        val single = mock(TencentBackend.Listener::class.java)
        client.requestLocationUpdates(
            TraceletLocationRequest(104, 10_000),
            recording, Looper.getMainLooper(),
        )
        backend.single(100, single)
        client.requestLocationUpdates(
            TraceletLocationRequest(100, 1_000),
            watcher, Looper.getMainLooper(),
        )
        assertEquals(1, registrations.continuous.size)
        assertEquals(1_000L, registrations.continuous.single().first.interval)
        assertEquals(TencentLocationRequest.ONLY_GPS_MODE, registrations.continuous.single().first.locMode)
        client.removeLocationUpdates(watcher)
        assertEquals(1, registrations.continuous.size)
        assertEquals(10_000L, registrations.continuous.single().first.interval)
        client.removeLocationUpdates(recording)
        assertTrue(registrations.continuous.isEmpty())
        assertEquals(1, registrations.singles.size)
        backend.stop(single)
        assertTrue(registrations.singles.isEmpty())
    }

    @Test fun failedNativeReplacementRestoresOneRegistrationThatCanBeStopped() = withSdk { backend, sdk, _ ->
        val registrations = SdkRegistrations(sdk)
        val client = TencentLocationClient(MemoryStore(), backend)
        client.configure("test-key")
        val callback = RecordingCallback()
        client.requestLocationUpdates(
            TraceletLocationRequest(104, 10_000),
            callback, Looper.getMainLooper(),
        )
        registrations.failNextStart = true
        assertThrows(IllegalStateException::class.java) {
            client.requestLocationUpdates(
                TraceletLocationRequest(100, 1_000),
                callback, Looper.getMainLooper(),
            )
        }
        assertEquals(1, registrations.continuous.size)
        assertEquals(10_000L, registrations.continuous.single().first.interval)
        assertEquals(TencentLocationRequest.HIGH_ACCURACY_MODE, registrations.continuous.single().first.locMode)
        assertTrue(registrations.continuous.single().first.isAllowGPS)
        assertFalse(registrations.continuous.single().first.isGpsFirst)
        client.removeLocationUpdates(callback)
        assertTrue(registrations.continuous.isEmpty())
    }

    @Test fun failedUnregisterDoesNotAppendAReplacement() = withSdk { backend, sdk, _ ->
        val registrations = SdkRegistrations(sdk)
        backend.initialize("test-key")
        val listener = mock(TencentBackend.Listener::class.java)
        backend.start(Acquisition(104, 10_000), listener)
        registrations.failNextStop = true
        assertThrows(IllegalStateException::class.java) {
            backend.start(Acquisition(100, 1_000), listener)
        }
        assertEquals(1, registrations.continuous.size)
        assertEquals(10_000L, registrations.continuous.single().first.interval)
        backend.stop(listener)
        assertTrue(registrations.continuous.isEmpty())
    }

    @Test fun sdkRegistrationFailureIsPropagatedAndItsListenerIsCleanedUp() = withSdk { backend, sdk, _ ->
        backend.initialize("test-key")
        val listener = mock(TencentBackend.Listener::class.java)
        whenever(sdk.requestLocationUpdates(any(TencentLocationRequest::class.java),
            any(TencentLocationListener::class.java), any(Looper::class.java))).thenReturn(2)
        val error = assertThrows(IllegalStateException::class.java) {
            backend.start(Acquisition(100, 1_000), listener)
        }
        assertTrue(error.message!!.contains("native code 2"))
        backend.stop(listener)
        verify(sdk, times(1)).removeUpdates(any(TencentLocationListener::class.java))
    }

    @Test fun permissionRegistrationFailureHasSecurityExceptionSemantics() = withSdk { backend, sdk, _ ->
        backend.initialize("test-key")
        whenever(sdk.requestLocationUpdates(any(TencentLocationRequest::class.java),
            any(TencentLocationListener::class.java), any(Looper::class.java))).thenReturn(1)
        assertThrows(SecurityException::class.java) {
            backend.start(Acquisition(100, 1_000), mock(TencentBackend.Listener::class.java))
        }
    }
}
