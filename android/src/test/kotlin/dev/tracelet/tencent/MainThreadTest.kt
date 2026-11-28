package dev.tracelet.tencent

import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class MainThreadTest {
    @Test fun cachedReadsReturnToWorkersBeforeDeliveringOnMain() {
        val store = MemoryStore()
        val backend = FakeBackend().apply { cached = fix() }
        val client = TencentLocationClient(store, backend)
        client.configure("test-key")
        val callbacks = mutableListOf<Looper?>()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val call = worker.submit {
                client.getLastLocation(
                    { callbacks.add(Looper.myLooper()) },
                    { throw AssertionError(it) },
                )
            }
            call.get(1, TimeUnit.SECONDS)
            assertTrue(callbacks.isEmpty())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(Looper.getMainLooper()), callbacks)
        } finally {
            worker.shutdownNow()
        }
    }

    @Test fun workerRequestsRunOnMainAndFailuresPropagateToTheWorker() {
        val main = MainThread()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Boolean> { main.call { Looper.myLooper() == Looper.getMainLooper() } }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!result.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            assertTrue(result.get(1, TimeUnit.SECONDS))

            val failure = worker.submit<Unit> { main.call { throw IllegalStateException("Worker acquisition failed") } }
            while (!failure.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            val error = assertThrows(ExecutionException::class.java) { failure.get(1, TimeUnit.SECONDS) }
            assertEquals("Worker acquisition failed", error.cause!!.message)
        } finally {
            worker.shutdownNow()
        }
    }
}
