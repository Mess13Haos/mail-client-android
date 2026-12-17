package com.example.mailclient

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

object AccountSyncLocks {
    private val locks = ConcurrentHashMap<String, Mutex>()
    fun getLock(email: String): Mutex {
        return locks.computeIfAbsent(email.trim().lowercase()) { Mutex() }
    }
}

class MailSyncRepository(context: Context) {

    private val appContext = context.applicationContext

    val dbHelper = MailDatabaseHelper.getInstance(appContext)

    fun getAuthoritativeLastNotifiedUid(accountEmail: String, folderName: String = "INBOX"): Long {
        val db = dbHelper.readableDatabase
        return dbHelper.getLastNotifiedUid(db, accountEmail.trim().lowercase(), folderName)
    }

    data class SyncResult(
        val pendingEventsToDispatch: List<MailDatabaseHelper.PendingNotificationEvent>,
        val uidsToDismiss: List<Long>,
        val uidValidityChanged: Boolean
    )

    suspend fun processSyncAtomic(
        accountEmail: String,
        presetLabel: String,
        folderName: String = "INBOX",
        serverUidValidity: Long,
        unreadMessages: List<ImapConnector.NewMailInfo>?,
        newlyReceivedMessages: List<ImapConnector.NewMailInfo>?
    ): SyncResult {
        val lock = AccountSyncLocks.getLock(accountEmail)
        return lock.withLock {
            val db = dbHelper.writableDatabase
            db.beginTransaction()
            try {
                val emailKey = accountEmail.trim().lowercase()

                var uidValidityChanged = false
                if (serverUidValidity > 0L) {
                    val savedValidity = dbHelper.getSavedUidValidity(db, emailKey, folderName)
                    if (savedValidity > 0L && serverUidValidity < savedValidity) {
                        com.example.mailclient.MailLogger.w(appContext, "MailSyncRepository", "Ignoring stale sync result for $emailKey (serverValidity=$serverUidValidity, savedValidity=$savedValidity)")
                        db.setTransactionSuccessful()
                        return@withLock SyncResult(emptyList(), emptyList(), false)
                    }
                    if (savedValidity > 0L && savedValidity != serverUidValidity) {
                        dbHelper.clearNotifiedUidsForAccount(db, emailKey)
                        dbHelper.saveLastNotifiedUid(db, emailKey, folderName, 0L)
                        uidValidityChanged = true
                    }
                    dbHelper.saveUidValidity(db, emailKey, folderName, serverUidValidity)
                }

                val currentNotifiedUids = dbHelper.getNotifiedUids(db, emailKey)

                val unreadUids = unreadMessages?.mapTo(mutableSetOf()) { it.uid }
                val uidsToDismiss = if (unreadUids != null) {
                    currentNotifiedUids.filter { it !in unreadUids }
                } else emptyList()

                if (uidsToDismiss.isNotEmpty()) {
                    uidsToDismiss.forEach { readUid ->
                        dbHelper.removeNotifiedUid(db, emailKey, readUid)
                    }
                }

                val candidates = (unreadMessages.orEmpty() + newlyReceivedMessages.orEmpty())
                    .distinctBy { it.stableId() }

                candidates.forEach { mail ->
                    val identity = mail.stableId()
                    val isSeen = dbHelper.isMessageSeen(db, emailKey, identity)
                    val isNotified = mail.uid in currentNotifiedUids

                    if (!isSeen && !isNotified) {
                        val eventKey = "${emailKey}_${serverUidValidity}_${mail.uid}"
                        val event = MailDatabaseHelper.PendingNotificationEvent(
                            eventKey = eventKey,
                            accountEmail = accountEmail,
                            presetLabel = presetLabel,
                            uid = mail.uid,
                            sender = mail.from,
                            subject = mail.subject,
                            messageIdentity = identity
                        )
                        // Отметка «видно» ставится только после реальной отправки
                        // карточки (см. dispatchPendingNotifications). Если ставить её
                        // здесь, при неудачной отправке письмо на следующих проверках
                        // отсеивалось бы как уже увиденное и карточка не появилась бы.
                        dbHelper.addPendingNotification(db, event)
                    }
                }

                db.setTransactionSuccessful()

                val pendingToDispatch = dbHelper.getPendingNotifications(db, emailKey)
                SyncResult(
                    pendingEventsToDispatch = pendingToDispatch,
                    uidsToDismiss = uidsToDismiss,
                    uidValidityChanged = uidValidityChanged
                )
            } finally {
                db.endTransaction()
            }
        }
    }

    suspend fun dispatchPendingNotifications(context: Context, accountEmail: String, presetLabel: String) {
        val lock = AccountSyncLocks.getLock(accountEmail)
        lock.withLock {
            val db = dbHelper.writableDatabase
            val reservedEvents = dbHelper.reservePendingNotifications(db, accountEmail)
            if (reservedEvents.isEmpty()) return@withLock
            var shown = 0

            val savedValidity = dbHelper.getSavedUidValidity(db, accountEmail, "INBOX")

            reservedEvents.forEach { event ->
                val notificationId = MailNotificationState.notificationId(
                    email = event.accountEmail,
                    uid = event.uid,
                    folderName = "INBOX",
                    uidValidity = savedValidity
                )

                val success = NotificationHelper.showNewMailNotification(
                    context = context,
                    notificationId = notificationId,
                    accountEmail = event.accountEmail,
                    presetLabel = presetLabel,
                    uid = event.uid,
                    from = event.sender,
                    subject = event.subject
                )

                if (success) {
                    shown++
                    db.beginTransaction()
                    try {
                        dbHelper.removePendingNotification(db, event.eventKey)
                        dbHelper.addNotifiedUid(db, event.accountEmail, event.uid)
                        // Курсор по ящику двигается только по показанным карточкам,
                        // иначе письма «съедаются» без уведомления.
                        if (event.uid > dbHelper.getLastNotifiedUid(db, event.accountEmail, "INBOX")) {
                            dbHelper.saveLastNotifiedUid(db, event.accountEmail, "INBOX", event.uid)
                        }
                        dbHelper.markMessageSeen(
                            db, event.accountEmail.trim().lowercase(), event.messageIdentity
                        )
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                } else {
                    com.example.mailclient.MailLogger.w(appContext, "MailSyncRepository", "Notification failed or permission denied for ${event.accountEmail} (eventKey=${event.eventKey}). Reverting reservation.")
                    dbHelper.unreservePendingNotification(db, event.eventKey)
                }
            }

            MailLogger.i(
                appContext, "MailSyncRepository",
                "Dispatch for $accountEmail: reserved=${reservedEvents.size}, shown=$shown"
            )
        }
    }

    fun dismissNotifications(context: Context, accountEmail: String, uidsToDismiss: List<Long>) {
        val db = dbHelper.writableDatabase
        val emailKey = accountEmail.trim().lowercase()
        val savedValidity = dbHelper.getSavedUidValidity(db, emailKey, "INBOX")
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        uidsToDismiss.forEach { uid ->
            // Отменяем карточку по любому возможному ID (с текущей validity и с 0L),
            // чтобы смена UIDVALIDITY не оставила сироту-карточку в шторке.
            val notificationId = MailNotificationState.notificationId(emailKey, uid, "INBOX", savedValidity)
            manager.cancel(notificationId)
            manager.cancel(MailNotificationState.notificationId(emailKey, uid, "INBOX", 0L))
            dbHelper.removeNotifiedUid(db, emailKey, uid)
            dbHelper.removePendingNotificationForUid(db, emailKey, uid)
            CredentialStore.removeNotifiedUid(context, emailKey, uid)
            CredentialStore.removePendingNotification(context, emailKey, uid)
        }
    }
}
