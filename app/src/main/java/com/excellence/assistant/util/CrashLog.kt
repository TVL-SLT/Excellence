package com.excellence.assistant.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * On-device crash capture. Writes every uncaught exception and coroutine
 * failure to files/ex_crash.log so the cause can be read from the phone —
 * no laptop or logcat needed.
 */
object CrashLog {

    private const val TAG = "EXCrash"
    private const val FILE = "ex_crash.log"
    private const val MAX_LEN = 8000

    @Volatile
    var lastCrash: String = ""
        private set

    fun install(context: Context) {
        val app = context.applicationContext
        lastDir = app.filesDir
        val file = File(app.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                write(file, "Uncaught on thread ${thread.name}", throwable)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to write crash log", e)
            }
            previous?.uncaughtException(thread, throwable)
        }
        lastCrash = try {
            file.readText().takeLast(MAX_LEN)
        } catch (e: Exception) {
            ""
        }
    }

    fun coroutineHandler(): CoroutineExceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.e(TAG, "Coroutine failed", throwable)
            try {
                write(file(), "Coroutine failed", throwable)
            } catch (e: Exception) {
            }
        }

    fun log(throwable: Throwable) {
        try {
            write(file(), "Logged", throwable)
        } catch (e: Exception) {
        }
    }

    fun read(context: Context): String = try {
        File(context.applicationContext.filesDir, FILE).readText().takeLast(MAX_LEN)
    } catch (e: Exception) {
        ""
    }

    fun clear(context: Context) {
        try {
            File(context.applicationContext.filesDir, FILE).delete()
        } catch (e: Exception) {
        }
        lastCrash = ""
    }

    private fun file(): File = File(lastDir, FILE)

    // Set once by install(); avoids needing a Context in coroutine handlers.
    @Volatile
    private var lastDir: File? = null

    private fun write(file: File, header: String, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val text = "=== $stamp $header\n$sw\n"
        file.appendText(text)
        lastCrash = text.takeLast(MAX_LEN)
        Log.e(TAG, header, throwable)
    }
}
