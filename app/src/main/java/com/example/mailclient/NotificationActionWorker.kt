package com.example.mailclient

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Выполняет действие из уведомления («Прочитано» / «Спам» / «Удалить»).
 *
 * Раньше это делалось прямо в BroadcastReceiver через goAsync(), у которого лимит
 * около 10 секунд, а внутри — полный IMAP-логин. На медленной сети действие терялось
 * молча. WorkManager дожидается сети и повторяет попытку при сбое.
 */
class NotificationActionWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val email = inputData.getString(NotificationHelper.EXTRA_EMAIL) ?: return Result.failure()
        val presetLabel = inputData.getString(NotificationHelper.EXTRA_PRESET_LABEL) ?: return Result.failure()
        val uid = inputData.getLong(NotificationHelper.EXTRA_UID, -1L)
        if (uid < 0) return Result.failure()
        val action = inputData.getString(KEY_ACTION) ?: return Result.failure()

        val account = CredentialStore.loadAccounts(applicationContext)
            .firstOrNull { it.email.equals(email, ignoreCase = true) }
            ?: return Result.failure()

        val preset = ImapConnector.presets.firstOrNull {
            it.label.equals(presetLabel, ignoreCase = true) ||
                presetLabel.startsWith(it.label, ignoreCase = true) ||
                it.label.startsWith(presetLabel, ignoreCase = true)
        } ?: ImapConnector.presets.firstOrNull { it.label.startsWith("Свой сервер") }
            ?: ImapConnector.presets[0]

        // Сохранённые хост/порт аккаунта важнее пресета: для «Своего сервера»
        // в пресете host пустой, и раньше действия уведомления там не работали.
        val host = account.host.ifBlank { preset.host }
        val port = if (account.port > 0) account.port else preset.port

        val result = when (action) {
            NotificationHelper.ACTION_MARK_READ ->
                ImapConnector.markAsReadByUid(host, port, account.email, account.password, uid)
            NotificationHelper.ACTION_SPAM ->
                ImapConnector.moveToSpamByUid(host, port, account.email, account.password, uid)
            NotificationHelper.ACTION_DELETE ->
                ImapConnector.moveToTrashByUid(host, port, account.email, account.password, uid)
            else -> return Result.failure()
        }

        if (result.isSuccess) {
            NotificationHelper.dismissNotification(applicationContext, account.email, uid)
            return Result.success()
        }

        val exception = result.exceptionOrNull()
        if (exception is kotlinx.coroutines.CancellationException) throw exception

        val message = exception?.message.orEmpty().lowercase()
        val isNotFound = listOf("не найден", "не найдено", "not found").any { message.contains(it) }
        if (isNotFound) {
            // Письма уже нет на сервере (удалено с другого устройства) — убираем карточку
            // и локальное состояние, иначе она повиснет в шторке навсегда.
            NotificationHelper.dismissNotification(applicationContext, account.email, uid)
            return Result.success()
        }

        MailLogger.e(
            applicationContext,
            "NotificationActionWorker",
            "Failed to process $action for ${account.email}, UID $uid (attempt ${runAttemptCount + 1})",
            exception
        )
        return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
    }

    companion object {
        const val KEY_ACTION = "extra_action"
        private const val MAX_ATTEMPTS = 3
    }
}
