package com.aleksejeei.amini.core.logging

import android.util.Log

class AppLogger(private val enabled: Boolean) {
    fun warning(tag: String, message: String) {
        if (enabled) Log.w(tag, message)
    }

    fun error(tag: String, message: String, error: Throwable? = null) {
        if (enabled) Log.e(tag, message, error)
    }
}
