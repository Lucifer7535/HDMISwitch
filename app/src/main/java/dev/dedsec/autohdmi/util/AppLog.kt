package dev.dedsec.autohdmi.util

import android.util.Log

object AppLog {
    private const val TAG = "AutoHdmi"

    fun d(message: String) = Log.d(TAG, message)
    fun w(message: String, tr: Throwable? = null) = Log.w(TAG, message, tr)
    fun e(message: String, tr: Throwable? = null) = Log.e(TAG, message, tr)
}
