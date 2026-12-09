package com.example.mailclient

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

object NotificationHelper {
    const val CHANNEL_ID = "new_mail_channel"
    const val ACTION_MARK_READ = "com.example.mailclient.ACTION_MARK_READ"
    const val ACTION_SPAM = "com.example.mailclient.ACTION_SPAM"
    const val ACTION_DELETE = "com.example.mailclient.ACTION_DELETE"

    const val EXTRA_EMAIL = "extra_email"
    const val EXTRA_PRESET_LABEL = "extra_preset_label"
    const val EXTRA_UID = "extra_uid"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    const val EXTRA_TARGET_EMAIL = "target_email"
    const val EXTRA_TARGET_UID = "target_uid"
    const val EXTRA_TARGET_FOLDER = "target_folder"

    fun isNotificationAllowed(context: Context): Boolean {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return false
        // В режиме «Не беспокоить» (без исключений) новые письма не шлют карточки в шторку.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
            if (permission != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = manager.getNotificationChannel(CHANNEL_ID)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    fun dismissNotification(context: Context, accountEmail: String, uid: Long) {
        val repository = MailSyncRepository(context)
        val emailKey = accountEmail.trim().lowercase()
        val savedValidity = repository.dbHelper.getSavedUidValidity(
            repository.dbHelper.readableDatabase,
            emailKey,
            "INBOX"
        )
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Отменяем карточку по любому из возможных ID: с текущей UIDVALIDITY и с дефолтной 0L,
        // чтобы смена validity на сервере не мешала снятию карточки.
        val notificationIds = setOf(
            MailNotificationState.notificationId(emailKey, uid, "INBOX", savedValidity),
            MailNotificationState.notificationId(emailKey, uid, "INBOX", 0L)
        )
        notificationIds.forEach { manager.cancel(it) }
        val db = repository.dbHelper.writableDatabase
        repository.dbHelper.removeNotifiedUid(db, emailKey, uid)
        // Удаляем pending-запись независимо от validity, под которой она была создана.
        repository.dbHelper.removePendingNotificationForUid(db, emailKey, uid)
        // Синхронизируем дублирующее хранилище в SharedPreferences.
        CredentialStore.removeNotifiedUid(context, emailKey, uid)
        CredentialStore.removePendingNotification(context, emailKey, uid)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundUri = resolveSoundUri(context)
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            manager.createNotificationChannel(buildChannel(soundUri))
            return
        }
        // Система не разрешает менять настройки уже созданного канала. Если звук,
        // выбранный в настройках приложения, отличается от звука канала, канал нужно
        // пересоздать — иначе выбранный рингтон молча игнорировался.
        // Побочный эффект: пользовательские правки этого канала (важность) сбросятся.
        if (existing.sound != soundUri) {
            manager.deleteNotificationChannel(CHANNEL_ID)
            manager.createNotificationChannel(buildChannel(soundUri))
        }
    }

    private fun resolveSoundUri(context: Context): Uri {
        val soundUriStr = ThemeStore.getNotificationSoundUri(context)
        return if (soundUriStr.isNotBlank()) {
            Uri.parse(soundUriStr)
        } else {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildChannel(soundUri: Uri): NotificationChannel {
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        return NotificationChannel(
            CHANNEL_ID,
            "Новые письма",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(soundUri, audioAttributes)
            enableVibration(true)
        }
    }

    fun showNewMailNotification(
        context: Context,
        notificationId: Int,
        accountEmail: String,
        presetLabel: String,
        uid: Long,
        from: String,
        subject: String
    ): Boolean {
        if (!isNotificationAllowed(context)) {
            com.example.mailclient.MailLogger.w(context, "NotificationHelper", "Notifications disabled or permission not granted for $accountEmail")
            return false
        }

        ensureChannel(context)

        fun actionIntent(action: String): PendingIntent {
            val intent = Intent(context, NotificationActionReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_EMAIL, accountEmail)
                putExtra(EXTRA_PRESET_LABEL, presetLabel)
                putExtra(EXTRA_UID, uid)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
            return PendingIntent.getBroadcast(
                context,
                (accountEmail + action + uid).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET_EMAIL, accountEmail)
            putExtra(EXTRA_TARGET_UID, uid)
            putExtra(EXTRA_TARGET_FOLDER, "INBOX")
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context, notificationId, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUriStr = ThemeStore.getNotificationSoundUri(context)
        val soundUri = if (soundUriStr.isNotBlank()) Uri.parse(soundUriStr) else null

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(from)
            .setContentText(subject)
            .setSubText(accountEmail)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Прочитано", actionIntent(ACTION_MARK_READ))
            .addAction(0, "Спам", actionIntent(ACTION_SPAM))
            .addAction(0, "Удалить", actionIntent(ACTION_DELETE))

        if (soundUri != null) {
            builder.setSound(soundUri)
        }

        val notification = builder.build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return try {
            manager.notify(notificationId, notification)
            true
        } catch (e: Exception) {
            com.example.mailclient.MailLogger.e(context, "NotificationHelper", "Failed to dispatch notification for $accountEmail", e)
            false
        }
    }
}
