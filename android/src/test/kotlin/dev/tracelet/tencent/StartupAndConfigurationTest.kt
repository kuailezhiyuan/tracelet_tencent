package dev.tracelet.tencent

import android.os.Looper
import com.ikolvi.tracelet.sdk.wrapper.TraceletActivityRecognitionClient
import com.ikolvi.tracelet.sdk.wrapper.TraceletEventExtractor
import com.ikolvi.tracelet.sdk.wrapper.TraceletGeofencingClient
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationRequest
import com.ikolvi.tracelet.sdk.wrapper.TraceletServices
import com.ikolvi.tracelet.sdk.wrapper.TraceletServicesProvider
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when` as whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class StartupAndConfigurationTest {
    @Test fun startupRegistersWithoutFlutterAndDelegatesNonLocationServices() {
        val context = RuntimeEnvironment.getApplication()
        val original = mock(TraceletServicesProvider::class.java)
        val motion = mock(TraceletActivityRecognitionClient::class.java)
        val fences = mock(TraceletGeofencingClient::class.java)
        val extractor = mock(TraceletEventExtractor::class.java)
        whenever(original.getActivityRecognitionClient(context)).thenReturn(motion)
        whenever(original.getGeofencingClient(context)).thenReturn(fences)
        whenever(original.getEventExtractor()).thenReturn(extractor)
        TraceletServices.setProvider(original)

        Robolectric.buildContentProvider(TencentStartupProvider::class.java).create()
        val installed = TraceletServices.getProvider(context)
        val client = installed.getLocationClient(context) as TencentLocationClient
        assertNotSame(original, installed)
        assertSame(client, installed.getLocationClient(context))
        assertSame(motion, installed.getActivityRecognitionClient(context))
        assertSame(fences, installed.getGeofencingClient(context))
        assertSame(extractor, installed.getEventExtractor())
        assertEquals(false, client.status(true)["initialized"])
        assertSame(TencentRuntime.install(context), TencentRuntime.requireInstalled())

        val plugin = TraceletTencentPlugin()
        val result = RecordingResult()
        plugin.onMethodCall(MethodCall("configure", mapOf(
            "androidApiKey" to "test-key",
        )), result)
        assertNull(result.errorCode)
        assertTrue(result.successCalled)
        assertEquals("test-key", PreferencesConfigurationStore(context).load().apiKey)
        assertEquals(false, client.status(true)["initialized"])

        val binding = mock(FlutterPlugin.FlutterPluginBinding::class.java)
        whenever(binding.binaryMessenger).thenReturn(mock(BinaryMessenger::class.java))
        plugin.onAttachedToEngine(binding)
        plugin.onDetachedFromEngine(binding)
        assertSame(installed, TraceletServices.getProvider(context))
        assertTrue(TencentRuntime.requireInstalled().isCurrentProvider())
    }

    @Test fun persistedConfigurationRecoversWithoutADartSetupCall() {
        val context = RuntimeEnvironment.getApplication()
        PreferencesConfigurationStore(context).save(Configuration("persisted-key"))
        val backend = FakeBackend()
        val recovered = TencentLocationClient(PreferencesConfigurationStore(context), backend)
        recovered.requestLocationUpdates(
            TraceletLocationRequest(100, 1_000), RecordingCallback(), Looper.getMainLooper(),
        )
        assertEquals("persisted-key", backend.lockedKey)
        assertTrue(backend.initialized)
        assertEquals("persisted-key", PreferencesConfigurationStore(context).load().apiKey)
    }

    @Test fun startupManifestIsEarlyAndNotExported() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val provider = document.getElementsByTagName("provider").item(0).attributes
        assertEquals("200", provider.getNamedItem("android:initOrder").nodeValue)
        assertEquals("false", provider.getNamedItem("android:exported").nodeValue)
        assertTrue(provider.getNamedItem("android:authorities").nodeValue
            .endsWith(".tracelet-tencent-startup"))
    }

    private class RecordingResult : MethodChannel.Result {
        var successCalled = false
        var errorCode: String? = null
        override fun success(result: Any?) { successCalled = true }
        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
            this.errorCode = errorCode
        }
        override fun notImplemented() { throw AssertionError("Method was not implemented") }
    }
}
