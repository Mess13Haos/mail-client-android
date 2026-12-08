package com.example.mailclient

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

object UpdateChecker {

    private const val OWNER = "Mess13Haos"
    private const val REPO = "mail-client-android"
    private const val API_URL = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"

    data class ReleaseInfo(
        val version: String,
        val downloadUrl: String,
        val notes: String
    )

    suspend fun checkForUpdate(currentVersion: String): Result<ReleaseInfo?> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = URL(API_URL).openConnection() as HttpURLConnection
            connection!!.setRequestProperty("Accept", "application/vnd.github+json")
            connection!!.setRequestProperty("User-Agent", "MailClientApp")
            connection!!.connectTimeout = 10000
            connection!!.readTimeout = 10000

            val responseCode = connection!!.responseCode
            if (responseCode != 200) {
                return@withContext Result.failure(Exception("GitHub вернул код $responseCode"))
            }

            val text = connection!!.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)

            val tagName = json.getString("tag_name")
            val notes = json.optString("body", "")
            val assets = json.getJSONArray("assets")

            var apkUrl: String? = null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.getString("name")
                if (name.endsWith(".apk")) {
                    apkUrl = asset.getString("browser_download_url")
                    break
                }
            }

            if (apkUrl == null) {
                return@withContext Result.failure(Exception("В последнем релизе нет .apk файла"))
            }

            val remoteVersion = tagName.removePrefix("v").removePrefix("V")

            if (isNewerVersion(remoteVersion, currentVersion)) {
                Result.success(ReleaseInfo(remoteVersion, apkUrl, notes))
            } else {
                Result.success(null)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { connection?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val remoteParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val localParts = local.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLength = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLength) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    fun downloadAndInstall(context: Context, downloadUrl: String, onStarted: () -> Unit) {
        // Receiver регистрируется на applicationContext: раньше он держал ссылку на
        // Activity и оставался зарегистрированным навсегда, если загрузка падала
        // или была отменена (ACTION_DOWNLOAD_COMPLETE тогда не приходит).
        val appContext = context.applicationContext
        val downloadManager = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(downloadUrl))
            .setTitle("Обновление MailClient")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_DOWNLOADS, "update.apk")

        val downloadId = downloadManager.enqueue(request)
        onStarted()

        val unregistered = AtomicBoolean(false)
        val handler = Handler(Looper.getMainLooper())
        val holder = arrayOfNulls<BroadcastReceiver>(1)
        val release: () -> Unit = {
            if (unregistered.compareAndSet(false, true)) {
                holder[0]?.let { runCatching { appContext.unregisterReceiver(it) } }
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id != downloadId) return
                release()
                val uri = downloadManager.getUriForDownloadedFile(downloadId)
                if (uri == null) {
                    MailLogger.e(appContext, "UpdateChecker", "Downloaded APK is missing (id $downloadId)", null)
                    return
                }
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { appContext.startActivity(installIntent) }
                    .onFailure { MailLogger.e(appContext, "UpdateChecker", "Cannot open installer", it) }
            }
        }

        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        holder[0] = receiver
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        // Страховка: если загрузка отменена или упала, широковещательное сообщение не
        // придёт и receiver висел бы в процессе до смерти приложения.
        handler.postDelayed(
            {
                if (!unregistered.get()) {
                    release()
                    MailLogger.w(appContext, "UpdateChecker", "Download $downloadId did not finish, receiver released")
                }
            },
            RECEIVER_RELEASE_TIMEOUT_MS
        )
    }

    private const val RECEIVER_RELEASE_TIMEOUT_MS = 10L * 60L * 1000L
}