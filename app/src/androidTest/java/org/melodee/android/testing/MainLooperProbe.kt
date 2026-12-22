package org.melodee.android.testing

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Measures scheduling gaps on the process main looper; not a frame-rendering benchmark. */
class MainLooperProbe {
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val last = AtomicLong(SystemClock.uptimeMillis())
    private val maximumGap = AtomicLong(0)

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            maximumGap.accumulateAndGet(now - last.getAndSet(now)) { a, b -> maxOf(a, b) }
            if (running.get()) main.postDelayed(this, 16)
        }
    }

    fun start() {
        last.set(SystemClock.uptimeMillis())
        maximumGap.set(0)
        running.set(true)
        main.post(tick)
    }

    fun stop(): Long {
        running.set(false)
        main.removeCallbacks(tick)
        return maximumGap.get()
    }
}
