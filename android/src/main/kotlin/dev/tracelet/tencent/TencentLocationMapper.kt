package dev.tracelet.tencent

import android.location.Location
import android.os.Bundle
import androidx.core.location.LocationCompat
import com.tencent.map.geolocation.TencentLocation
import com.tencent.map.geolocation.TencentLocationManager

internal object TencentLocationMapper {
    fun toAndroid(fix: TencentLocation): Location {
        require(fix.coordinateType == TencentLocationManager.COORDINATE_TYPE_WGS84) {
            "Tencent returned a non-WGS84 location"
        }
        val rawProvider = fix.provider ?: "unknown"
        val source = fix.sourceProvider ?: rawProvider
        val isMock = fix.isMockGps > 0 || rawProvider == TencentLocation.FAKE
        val gnss = !isMock && rawProvider != TencentLocation.CACHE_PROVIDER &&
            (source in GNSS || rawProvider in GNSS)
        val provider = when {
            isMock -> "tencent"
            gnss -> "gps"
            rawProvider == TencentLocation.FUSED_PROVIDER -> "fused"
            source in NETWORK || rawProvider in NETWORK -> "network"
            else -> "tencent"
        }
        return Location(provider).apply {
            latitude = fix.latitude
            longitude = fix.longitude
            accuracy = fix.accuracy
            time = fix.time
            // Tencent reports elapsed realtime in milliseconds; Android uses nanoseconds.
            elapsedRealtimeNanos = fix.elapsedRealtime * 1_000_000L
            // Network SDK results use zero for unavailable speed/altitude.
            // Only GNSS results provide evidence to set Android's has* flags.
            if (gnss) {
                if (fix.speed.isFinite() && fix.speed >= 0) speed = fix.speed
                if (fix.bearing.isFinite() && fix.bearing in 0f..360f) bearing = fix.bearing % 360f
                if (fix.altitude.isFinite()) altitude = fix.altitude
            }
            if (isMock) LocationCompat.setMock(this, true)
            extras = Bundle().apply {
                putString("tencent_provider", rawProvider)
                putString("tencent_source_provider", source)
                putBoolean("tencent_cached", rawProvider == TencentLocation.CACHE_PROVIDER)
                putInt("tencent_mock_gps", fix.isMockGps)
            }
        }
    }

    private val GNSS = setOf(
        TencentLocation.GPS_PROVIDER, TencentLocation.BEIDOU_PROVIDER, TencentLocation.RTK_PROVIDER,
    )
    private val NETWORK = setOf(
        TencentLocation.NETWORK_PROVIDER, TencentLocation.WIFI_PROVIDER,
        TencentLocation.CELL_PROVIDER, TencentLocation.COARSE_PROVIDER,
    )
}
