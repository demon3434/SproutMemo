package com.sproutmemo.android.data.remote

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagnosticLogger {
    private const val MAX_LOGS = 500
    private val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val dateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    fun log(tag: String, level: String, message: String, throwable: Throwable? = null) {
        val timestamp = dateFormat.format(Date())
        val exceptionStr = throwable?.let {
            "\n" + Log.getStackTraceString(it)
        } ?: ""
        val formattedMsg = "[$timestamp] [$level/$tag] $message$exceptionStr"

        when (level) {
            "D" -> Log.d(tag, message, throwable)
            "I" -> Log.i(tag, message, throwable)
            "W" -> Log.w(tag, message, throwable)
            "E" -> Log.e(tag, message, throwable)
            else -> Log.i(tag, message, throwable)
        }

        synchronized(logs) {
            if (logs.size >= MAX_LOGS) {
                logs.removeAt(0)
            }
            logs.add(formattedMsg)
        }
    }

    fun getLogs(): String {
        return synchronized(logs) {
            logs.joinToString("\n")
        }
    }

    fun clear() {
        logs.clear()
    }
}
