package dev.tracelet.tencent

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

internal class MainThread {
    val handler = Handler(Looper.getMainLooper())

    fun <T> call(operation: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return operation()
        val task = FutureTask(operation)
        check(handler.post(task)) { "Could not dispatch Tencent location operation to the main thread" }
        try {
            return task.get()
        } catch (error: InterruptedException) {
            handler.removeCallbacks(task)
            task.cancel(false)
            Thread.currentThread().interrupt()
            throw error
        } catch (error: ExecutionException) {
            throw (error.cause ?: error)
        }
    }
}
