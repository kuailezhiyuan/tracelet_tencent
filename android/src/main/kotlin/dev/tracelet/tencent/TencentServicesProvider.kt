package dev.tracelet.tencent

import android.content.Context
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationClient
import com.ikolvi.tracelet.sdk.wrapper.TraceletServicesProvider

/** Only acquisition is replaced; geofences, motion and event decoding stay with the host. */
internal class TencentServicesProvider(
    original: TraceletServicesProvider,
    private val client: TraceletLocationClient,
) : TraceletServicesProvider by original {
    override fun getLocationClient(context: Context) = client
}
