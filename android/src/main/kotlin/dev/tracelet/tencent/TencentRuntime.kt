package dev.tracelet.tencent

import android.content.Context
import android.util.Log
import com.ikolvi.tracelet.sdk.wrapper.TraceletServices

internal object TencentRuntime {
    private var installation: Installation? = null

    @Synchronized
    fun install(context: Context): Installation {
        installation?.let {
            check(it.isCurrentProvider()) { "Another component replaced the Tencent Tracelet provider" }
            return it
        }
        val app = context.applicationContext
        val original = TraceletServices.getProvider(app)
        val client = TencentLocationClient(
            PreferencesConfigurationStore(app),
            NativeTencentBackend(app),
        )
        val provider = TencentServicesProvider(original, client)
        TraceletServices.setProvider(provider)
        return Installation(app, provider, client).also {
            installation = it
            Log.i("TraceletTencent", "Registered Tencent acquisition provider before Tracelet startup; SDK initialization deferred")
        }
    }

    @Synchronized
    fun requireInstalled(): Installation {
        val installed = checkNotNull(installation) {
            "Tencent startup provider did not run; check the app's merged AndroidManifest.xml"
        }
        check(installed.isCurrentProvider()) { "Another component replaced the Tencent Tracelet provider" }
        return installed
    }

    internal class Installation(
        private val context: Context,
        private val provider: TencentServicesProvider,
        val client: TencentLocationClient,
    ) {
        fun isCurrentProvider() = TraceletServices.getProvider(context) === provider
    }
}
