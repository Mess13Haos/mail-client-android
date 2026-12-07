package com.example.mailclient

import android.content.Context
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Файловый логгер приложения MailClient.
 * Пишет логи во внутреннее хранилище приложения (не требует дополнительных разрешений).
 * Поддерживает ротацию файлов: при превышении maxSizeBytes текущий файл переименовывается
 * в .1, старый .1 удаляется.
 *
 * Логи доступны для чтения через ADB:
 *   adb run-as com.example.mailclient cat /data/data/com.example.mailclient/files/mailclient.log
 *   adb pull /data/data/com.example.mailclient/files/mailclient.log
 */
object MailLogger {

    private const val LOG_FILE_NAME = "mailclient.log"
    private const val LOG_FILE_ROTATED = "mailclient.log.1"
    private const val MAX_LOG_SIZE_BYTES = 1_048_576L // 1 MB

    private var logFile: File? = null
    private var rotatedFile: File? = null
    private var isInitialized = false
    private val lock = Any()

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    /**
     * Инициализирует логгер. Вызывается один раз из MailApplication.onCreate().
     */
    fun init(context: Context) {
        synchronized(lock) {
            if (isInitialized) return
            val filesDir = context.filesDir
            logFile = File(filesDir, LOG_FILE_NAME)
            rotatedFile = File(filesDir, LOG_FILE_ROTATED)
            rotateIfNeeded()
            isInitialized = true
            d(context, "MailLogger", "Логгер инициализирован. Файл: ${logFile?.absolutePath}")
        }
    }

    private fun rotateIfNeeded() {
        val current = logFile ?: return
        if (current.exists() && current.length() >= MAX_LOG_SIZE_BYTES) {
            val rotated = rotatedFile ?: return
            try {
                if (rotated.exists()) rotated.delete()
                current.renameTo(rotated)
            } catch (_: Exception) {
                // Игнорируем ошибки ротации — продолжаем писать в текущий файл
            }
        }
    }

    private fun ensureInitialized(context: Context? = null) {
        if (!isInitialized) {
            // Если не инициализирован через Application, пробуем инициализировать лениво
            // (для случаев, когда логгер используется до onCreate Application)
            if (context != null) {
                init(context)
            }
        }
    }

    private fun formatMessage(tag: String, message: String, throwable: Throwable?): String {
        val time = dateFormat.format(Date())
        val throwablePart = if (throwable != null) {
            val sw = java.io.StringWriter()
            val pw = java.io.PrintWriter(sw)
            throwable.printStackTrace(pw)
            "\n${sw.toString()}"
        } else ""
        return "[$time] $tag: $message$throwablePart\n"
    }

    private fun writeToFile(context: Context?, tag: String, message: String, throwable: Throwable?) {
        ensureInitialized(context)
        val file = logFile ?: return
        val formatted = formatMessage(tag, message, throwable)
        try {
            rotateIfNeeded()
            FileWriter(file, true).use { writer ->
                writer.append(formatted)
            }
        } catch (_: IOException) {
            // Игнорируем ошибки записи в файл
        }
    }

    fun d(context: Context?, tag: String, message: String, throwable: Throwable? = null) {
        writeToFile(context, tag, message, throwable)
        android.util.Log.d(tag, message)
    }

    fun i(context: Context?, tag: String, message: String, throwable: Throwable? = null) {
        writeToFile(context, tag, message, throwable)
        android.util.Log.i(tag, message)
    }

    fun w(context: Context?, tag: String, message: String, throwable: Throwable? = null) {
        writeToFile(context, tag, message, throwable)
        android.util.Log.w(tag, message)
    }

    fun e(context: Context?, tag: String, message: String, throwable: Throwable? = null) {
        writeToFile(context, tag, message, throwable)
        android.util.Log.e(tag, message, throwable)
    }

    /**
     * Возвращает File текущего лог-файла (для ADB pull / run-as cat).
     */
    fun getLogFile(): File? = logFile

    /**
     * Читает содержимое лог-файла как строку.
     */
    fun readLogs(): String {
        val file = logFile ?: return "Лог-файл не найден"
        return if (file.exists()) file.readText() else "Лог-файл пуст или не создан"
    }

    /**
     * Очищает лог-файл.
     */
    fun clearLogs() {
        synchronized(lock) {
            logFile?.delete()
            rotatedFile?.delete()
        }
    }

}
