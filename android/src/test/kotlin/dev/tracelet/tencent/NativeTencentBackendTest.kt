package dev.tracelet.tencent

import android.os.Looper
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
        backend.single(Acquisition(104, 1_000), single)
        val continuousRequest = ArgumentCaptor.forClass(TencentLocationRequest::class.java)
        val singleRequest = ArgumentCaptor.forClass(TencentLocationRequest::class.java)
        val continuousListener = ArgumentCaptor.forClass(TencentLocationListener::class.java)
        val singleListener = ArgumentCaptor.forClass(TencentLocationListener::class.java)
        verify(sdk).requestLocationUpdates(continuousRequest.capture(), continuousListener.capture(), eq(Looper.getMainLooper()))
        verify(sdk).requestSingleFreshLocation(singleRequest.capture(), singleListener.capture(), eq(Looper.getMainLooper()))
        assertNotSame(continuousListener.value, singleListener.value)
        assertEquals(TencentLocationRequest.HIGH_ACCURACY_MODE, continuousRequest.value.locMode)
        assertTrue(continuousRequest.value.isAllowGPS)
        assertEquals(TencentLocationRequest.ONLY_NETWORK_MODE, singleRequest.value.locMode)
        assertFalse(singleRequest.value.isAllowGPS)
        assertFalse(singleRequest.value.isAllowCache)
        backend.stop(single)
        verify(sdk).removeUpdates(singleListener.value)
        verify(sdk, never()).removeUpdates(continuousListener.value)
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
