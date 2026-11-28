package dev.tracelet.tencent

import androidx.core.location.LocationCompat
import com.tencent.map.geolocation.TencentLocation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when` as whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class TencentLocationMapperTest {
    private val now = 1_700_000_100_000L
    private val elapsed = 100_000L

    private fun source(): TencentLocation = mock(TencentLocation::class.java).also {
        whenever(it.coordinateType).thenReturn(0)
        whenever(it.latitude).thenReturn(30.0)
        whenever(it.longitude).thenReturn(120.0)
        whenever(it.accuracy).thenReturn(5f)
        whenever(it.time).thenReturn(now - 1_000)
        whenever(it.elapsedRealtime).thenReturn(elapsed - 1_000)
        whenever(it.provider).thenReturn(TencentLocation.GPS_PROVIDER)
        whenever(it.sourceProvider).thenReturn(TencentLocation.GPS_PROVIDER)
        whenever(it.speed).thenReturn(1.5f)
        whenever(it.bearing).thenReturn(45f)
        whenever(it.altitude).thenReturn(20.0)
    }

    @Test fun gnssCoordinatesUnitsAndTimeArePreserved() {
        val fix = TencentLocationMapper.toAndroid(source(), elapsed, now)
        assertEquals("gps", fix.provider)
        assertEquals(30.0, fix.latitude, 0.0)
        assertEquals(120.0, fix.longitude, 0.0)
        assertEquals(now - 1_000, fix.time)
        assertEquals((elapsed - 1_000) * 1_000_000, fix.elapsedRealtimeNanos)
        assertEquals(1.5f, fix.speed)
        assertTrue(fix.hasSpeed())
        assertTrue(fix.hasBearing())
        assertTrue(fix.hasAltitude())
    }

    @Test fun measuredGnssZeroSpeedRemainsAValidMeasurement() {
        val source = source()
        whenever(source.speed).thenReturn(0f)
        val fix = TencentLocationMapper.toAndroid(source, elapsed, now)
        assertTrue(fix.hasSpeed())
        assertEquals(0f, fix.speed)
    }

    @Test fun networkZeroIsNotFabricatedAsMeasuredSpeedOrAltitude() {
        val source = source()
        whenever(source.provider).thenReturn(TencentLocation.NETWORK_PROVIDER)
        whenever(source.sourceProvider).thenReturn(TencentLocation.WIFI_PROVIDER)
        whenever(source.speed).thenReturn(0f)
        val fix = TencentLocationMapper.toAndroid(source, elapsed, now)
        assertEquals("network", fix.provider)
        assertFalse(fix.hasSpeed())
        assertFalse(fix.hasBearing())
        assertFalse(fix.hasAltitude())
    }

    @Test fun cachedSdkObjectDoesNotMakeAnOldFixFresh() {
        val source = source()
        whenever(source.provider).thenReturn(TencentLocation.CACHE_PROVIDER)
        whenever(source.elapsedRealtime).thenReturn(elapsed)
        whenever(source.time).thenReturn(now - 12_000)
        val fix = TencentLocationMapper.toAndroid(source, elapsed, now)
        assertEquals((elapsed - 12_000) * 1_000_000, fix.elapsedRealtimeNanos)
        assertEquals(now - 12_000, fix.time)
        assertTrue(fix.extras!!.getBoolean("tencent_cached"))
        assertFalse(fix.hasSpeed())
    }

    @Test fun missingMonotonicTimeUsesFixAgeInsteadOfCallbackTime() {
        val source = source()
        whenever(source.elapsedRealtime).thenReturn(0L)
        val fix = TencentLocationMapper.toAndroid(source, elapsed, now)
        assertEquals((elapsed - 1_000) * 1_000_000, fix.elapsedRealtimeNanos)
    }

    @Test fun sdkReportedMockFlagSurvivesConversion() {
        val source = source()
        whenever(source.isMockGps).thenReturn(1)
        val fix = TencentLocationMapper.toAndroid(source, elapsed, now)
        assertTrue(LocationCompat.isMock(fix))
        assertFalse(fix.hasSpeed())
        assertEquals(1, fix.extras!!.getInt("tencent_mock_gps"))
    }

    @Test fun gcj02CannotEnterTraceletsWgs84Pipeline() {
        val source = source()
        whenever(source.coordinateType).thenReturn(1)
        assertThrows(IllegalArgumentException::class.java) {
            TencentLocationMapper.toAndroid(source, elapsed, now)
        }
    }

    @Test fun invalidCoordinatesAndAccuracyAreRejected() {
        val source = source()
        whenever(source.latitude).thenReturn(Double.NaN)
        assertThrows(IllegalArgumentException::class.java) {
            TencentLocationMapper.toAndroid(source, elapsed, now)
        }
        whenever(source.latitude).thenReturn(30.0)
        whenever(source.accuracy).thenReturn(0f)
        assertThrows(IllegalArgumentException::class.java) {
            TencentLocationMapper.toAndroid(source, elapsed, now)
        }
    }

    @Test fun cacheFromBeforeBootIsNotRepresentedAsFreshMonotonicData() {
        val source = source()
        whenever(source.time).thenReturn(now - elapsed - 1_000)
        assertThrows(IllegalArgumentException::class.java) {
            TencentLocationMapper.toAndroid(source, elapsed, now)
        }
    }
}
