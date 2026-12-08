package com.example.mailclient

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/**
 * Принимает нажатие на действие уведомления и ставит задачу WorkManager.
 *
 * Сам IMAP-логин здесь не выполняется: BroadcastReceiver живёт ~10 секунд (goAsync),
 * чего на мобильной сети не хватает. Worker дождётся соединения и повторит попытку.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != NotificationHelper.ACTION_MARK_READ &&
            action != NotificationHelper.ACTION_SPAM &&
            action != NotificationHelper.ACTION_DELETE
        ) return

        val email = intent.getStringExtra(NotificationHelper.EXTRA_EMAIL) ?: return
        val presetLabel = intent.getStringExtra(NotificationHelper.EXTRA_PRESET_LABEL) ?: return
        val uid = intent.getLongExtra(NotificationHelper.EXTRA_UID, -1L)
        if (uid < 0) return

        val data = Data.Builder()
            .putString(NotificationActionWorker.KEY_ACTION, action)
            .putString(NotificationHelper.EXTRA_EMAIL, email)
            .putString(NotificationHelper.EXTRA_PRESET_LABEL, presetLabel)
            .putLong(NotificationHelper.EXTRA_UID, uid)
            .build()

        val request = OneTimeWorkRequestBuilder<NotificationActionWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(data)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            workName(action, email, uid),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    private fun workName(action: String, email: String, uid: Long): String =
        "notif_action_${action.substringAfterLast('.')}_${email.hashCode()}_$uid"
}
