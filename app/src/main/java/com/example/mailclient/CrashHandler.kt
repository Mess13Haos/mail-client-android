package com.example.mailclient

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Перехватчик необработанных исключений (crash handler).
 * Записывает детали краша во внутреннее хранилище приложения перед тем,
 * как передать управление системному обработчику.
 *
 * Crash-логи пишутся в отдельный файл:
 *   /data/data/com.example.mailclient/files/mailclient_crash.log
 *
 * Доступ через ADB:
 *   adb run-as com.example.mailclient cat /data/data/com.example.mailclient/files/mailclient_crash.log
 */
object CrashHandler {

    private const val CRASH_FILE_NAME = "mailclient_crash.log"
    private val dateFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    }

    private var defaultHandler: Thread.UncaughtExceptionHandler? = null

    /**
     * Устанавливает этот обработчик как обработчик по умолчанию для необработанных исключений.
     * Вызывается из MailApplication.onCreate().
     */
    fun install(context: Context) {
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            writeCrashToFile(context, thread, throwable)
            // Передаём управление стандартному обработчику (система покажет диалог "Приложение остановлено")
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun writeCrashToFile(context: Context, thread: Thread, throwable: Throwable) {
        val filesDir = context.filesDir
        val crashFile = File(filesDir, CRASH_FILE_NAME)
        val time = dateFormat.get()!!.format(Date())

        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)

        val crashReport = buildString {
            append("=== CRASH REPORT ===\n")
            append("Time: $time\n")
            @Suppress("DEPRECATION")
            append("Thread: ${thread.name} (id=${thread.id})\n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})\n")
            append("App: com.example.mailclient\n")
            append("Exception: ${throwable::class.simpleName}: ${throwable.message}\n")
            append("StackTrace:\n")
            append(sw.toString())
            append("====================\n\n")
        }

        try {
            FileWriter(crashFile, true).use { writer ->
                writer.append(crashReport)
            }
        } catch (_: Exception) {
            // Игнорируем ошибки записи crash-лога
        }

        // Также пишем в logcat
        android.util.Log.e("CrashHandler", "Uncaught exception: $crashReport")
    }
}
