package dev.dedsec.autohdmi.util

import android.os.Build
import java.util.concurrent.TimeUnit

object ProcessUtil {

    data class Result(val exitCode: Int, val output: String)

    /** Runs a command and returns its output, or null on timeout / failure. */
    fun exec(command: Array<String>, timeoutMs: Long = 2_500): Result? {
        return try {
            val process = ProcessBuilder(*command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitForMillis(timeoutMs)
            if (!finished) {
                process.destroy()
                return null
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            Result(process.exitValue(), output.trim())
        } catch (t: Throwable) {
            AppLog.w("Command failed: ${command.joinToString(" ")}", t)
            null
        }
    }

    fun which(binary: String): Boolean =
        exec(arrayOf("which", binary), 1_500)?.exitCode == 0

    /**
     * `Process.waitFor(long, TimeUnit)` only exists from API 26, so older
     * devices get a watchdog thread instead.
     */
    private fun Process.waitForMillis(timeoutMs: Long): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        }
        val watchdog = Thread {
            try {
                this.waitFor()
            } catch (_: Throwable) {
                // process was destroyed
            }
        }
        watchdog.isDaemon = true
        watchdog.start()
        watchdog.join(timeoutMs)
        return try {
            exitValue()
            true
        } catch (e: IllegalThreadStateException) {
            false
        }
    }
}
