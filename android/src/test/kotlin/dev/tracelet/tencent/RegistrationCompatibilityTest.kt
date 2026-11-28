package dev.tracelet.tencent

import android.os.Looper
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationClient
import com.ikolvi.tracelet.sdk.wrapper.TraceletLocationRequest
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class RegistrationCompatibilityTest {
    @Test fun optionalHostRegistrationResultReportsSuccessAndFailure() {
        // Upstream 3.8.9/3.8.10 do not expose this extra default method. The
        // MemoLanes host does; exercise its default implementation when present.
        val method = TraceletLocationClient::class.java.methods
            .firstOrNull { it.name == "requestLocationUpdatesWithResult" }
        assumeNotNull(method)
        val store = MemoryStore()
        val backend = FakeBackend()
        val client = TencentLocationClient(store, backend)
        client.configure("test-key")
        val results = mutableListOf<Result<Unit>>()
        val completion: (Result<Unit>) -> Unit = { results.add(it) }
        val callback = RecordingCallback()
        checkNotNull(method).invoke(client, TraceletLocationRequest(100, 1_000),
            callback, Looper.getMainLooper(), completion)
        assertTrue(results.single().isSuccess)
        method.invoke(client, TraceletLocationRequest(105, 1_000),
            callback, Looper.getMainLooper(), completion)
        assertTrue(results.last().isFailure)
    }
}
