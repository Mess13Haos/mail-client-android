package com.example.mailclient

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import org.json.JSONArray
import org.json.JSONObject

object CredentialStore {
    private const val PREFS_NAME = "secure_mail_prefs"
    private const val KEY_ACCOUNTS = "accounts_json"
    private const val KEY_ACTIVE_EMAIL = "active_email"
    private const val FALLBACK_STATUS_PREFS = "credential_store_status"
    private const val KEY_PLAINTEXT_FALLBACK = "plaintext_fallback"

    private val storeLock = Any()

    data class SavedAccount(
        val presetLabel: String,
        val email: String,
        val password: String,
        val host: String = "",
        val port: Int = 993,
        val smtpHost: String = "",
        val smtpPort: Int = 465,
        val lastNotifiedUid: Long = 0L
    )

    data class PendingNotification(
        val email: String,
        val uid: Long,
        val from: String,
        val subject: String,
        val messageId: String
    )

    @set:org.jetbrains.annotations.TestOnly
    var prefsFactory: ((Context) -> android.content.SharedPreferences)? = null
        set(value) {
            field = value
            cachedPrefs = null
        }

    @Volatile
    private var cachedPrefs: android.content.SharedPreferences? = null

    private fun getPrefs(context: Context): android.content.SharedPreferences {
        val custom = prefsFactory
        if (custom != null) {
            return custom(context)
        }
        val existing = cachedPrefs
        if (existing != null) {
            return existing
        }
        synchronized(storeLock) {
            val doubleCheck = cachedPrefs
            if (doubleCheck != null) {
                return doubleCheck
            }
            val prefs = try {
                val encrypted = createEncryptedPrefs(context)
                markPlaintextFallback(context, false)
                encrypted
            } catch (first: Throwable) {
                MailLogger.e(
                    context,
                    "CredentialStore",
                    "EncryptedSharedPreferences unavailable, retrying once",
                    first
                )
                try {
                    val encrypted = createEncryptedPrefs(context)
                    markPlaintextFallback(context, false)
                    encrypted
                } catch (second: Throwable) {
                    // Fallback оставляет приложение рабочим на устройствах с битым
                    // AndroidKeyStore, но пароли в таком файле лежат открытым текстом.
                    // Раньше это случалось молча — теперь видно в логе и по флагу.
                    MailLogger.e(
                        context,
                        "CredentialStore",
                        "Falling back to UNENCRYPTED SharedPreferences: passwords are stored in plain text",
                        second
                    )
                    markPlaintextFallback(context, true)
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }
            }
            cachedPrefs = prefs
            return prefs
        }
    }

    private fun createEncryptedPrefs(context: Context): android.content.SharedPreferences {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        return EncryptedSharedPreferences.create(
            PREFS_NAME,
            masterKeyAlias,
            context.applicationContext,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // Флаг лежит в отдельном незашифрованном файле: писать его в PREFS_NAME нельзя,
    // обычная запись повредила бы зашифрованный XML.
    private fun markPlaintextFallback(context: Context, enabled: Boolean) {
        runCatching {
            fallbackStatusPrefs(context).edit().putBoolean(KEY_PLAINTEXT_FALLBACK, enabled).apply()
        }
    }

    /**
     * true, если пароли приходится хранить без шифрования (битый AndroidKeyStore).
     * UI может показать это пользователю вместо тихой деградации защиты.
     */
    fun isUsingPlaintextFallback(context: Context): Boolean =
        fallbackStatusPrefs(context).getBoolean(KEY_PLAINTEXT_FALLBACK, false)

    private fun fallbackStatusPrefs(context: Context): android.content.SharedPreferences =
        context.applicationContext.getSharedPreferences(FALLBACK_STATUS_PREFS, Context.MODE_PRIVATE)

    fun loadAccounts(context: Context): List<SavedAccount> {
        synchronized(storeLock) {
            val prefs = getPrefs(context)
            val json = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
            val array = JSONArray(json)
            val result = mutableListOf<SavedAccount>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                result.add(
                    SavedAccount(
                        presetLabel = obj.getString("presetLabel"),
                        email = obj.getString("email"),
                        password = obj.getString("password"),
                        host = obj.optString("host", ""),
                        port = obj.optInt("port", 993),
                        smtpHost = obj.optString("smtpHost", ""),
                        smtpPort = obj.optInt("smtpPort", 465),
                        lastNotifiedUid = obj.optLong("lastNotifiedUid", 0L)
                    )
                )
            }
            return result
        }
    }

    private fun saveAccounts(context: Context, accounts: List<SavedAccount>) {
        synchronized(storeLock) {
            val array = JSONArray()
            accounts.forEach { acc ->
                val obj = JSONObject().apply {
                    put("presetLabel", acc.presetLabel)
                    put("email", acc.email)
                    put("password", acc.password)
                    put("host", acc.host)
                    put("port", acc.port)
                    put("smtpHost", acc.smtpHost)
                    put("smtpPort", acc.smtpPort)
                    put("lastNotifiedUid", acc.lastNotifiedUid)
                }
                array.put(obj)
            }
            getPrefs(context).edit().putString(KEY_ACCOUNTS, array.toString()).apply()
        }
    }

    fun addOrUpdateAccount(
        context: Context,
        presetLabel: String,
        email: String,
        password: String,
        host: String = "",
        port: Int = 993,
        smtpHost: String = "",
        smtpPort: Int = 465
    ) {
        synchronized(storeLock) {
            val accounts = loadAccounts(context).toMutableList()
            val existingIndex = accounts.indexOfFirst { it.email.equals(email, ignoreCase = true) }
            val newAccount = SavedAccount(
                presetLabel = presetLabel,
                email = email,
                password = password,
                host = host,
                port = port,
                smtpHost = smtpHost,
                smtpPort = smtpPort
            )
            if (existingIndex >= 0) {
                accounts[existingIndex] = newAccount
            } else {
                accounts.add(newAccount)
            }
            saveAccounts(context, accounts)
            setActiveEmail(context, email)
        }
        try {
            ImapIdleService.start(context)
        } catch (t: Throwable) {
            MailLogger.w(context, "CredentialStore", "Не удалось запустить ImapIdleService", t)
        }
    }

    fun removeAccount(context: Context, email: String) {
        synchronized(storeLock) {
            val accounts = loadAccounts(context).filterNot { it.email.equals(email, ignoreCase = true) }
            saveAccounts(context, accounts)
            if (getActiveEmail(context).equals(email, ignoreCase = true)) {
                setActiveEmail(context, accounts.firstOrNull()?.email ?: "")
            }
        }
        if (loadAccounts(context).isEmpty()) {
            try {
                ImapIdleService.stop(context)
            } catch (t: Throwable) {
                MailLogger.w(context, "CredentialStore", "Не удалось остановить ImapIdleService", t)
            }
        } else {
            try {
                ImapIdleService.start(context)
            } catch (t: Throwable) {
                MailLogger.w(context, "CredentialStore", "Не удалось запустить ImapIdleService", t)
            }
        }
    }

    fun setActiveEmail(context: Context, email: String) {
        synchronized(storeLock) {
            getPrefs(context).edit().putString(KEY_ACTIVE_EMAIL, email).apply()
        }
    }

    fun getActiveEmail(context: Context): String {
        synchronized(storeLock) {
            return getPrefs(context).getString(KEY_ACTIVE_EMAIL, "") ?: ""
        }
    }

    fun getActiveAccount(context: Context): SavedAccount? {
        val activeEmail = getActiveEmail(context)
        if (activeEmail.isBlank()) return null
        return loadAccounts(context).firstOrNull { it.email.equals(activeEmail, ignoreCase = true) }
    }

    fun getNotifiedUids(context: Context, email: String): Set<Long> {
        synchronized(storeLock) {
            val prefs = getPrefs(context)
            val json = prefs.getString("notified_uids_${email.lowercase()}", null) ?: return emptySet()
            return try {
                val array = JSONArray(json)
                val result = mutableSetOf<Long>()
                for (i in 0 until array.length()) {
                    result.add(array.getLong(i))
                }
                result
            } catch (_: Exception) {
                emptySet()
            }
        }
    }

    fun getPendingNotifications(context: Context, email: String): List<PendingNotification> {
        synchronized(storeLock) {
            val prefs = getPrefs(context)
            val json = prefs.getString("pending_notifs_${email.lowercase()}", null) ?: return emptyList()
            return try {
                val array = JSONArray(json)
                val result = mutableListOf<PendingNotification>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    result.add(
                        PendingNotification(
                            email = obj.getString("email"),
                            uid = obj.getLong("uid"),
                            from = obj.getString("from"),
                            subject = obj.getString("subject"),
                            messageId = obj.optString("messageId", "")
                        )
                    )
                }
                result
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun removeNotifiedUid(context: Context, email: String, uid: Long) {
        synchronized(storeLock) {
            val prefs = getPrefs(context)
            val key = "notified_uids_${email.lowercase()}"
            val json = prefs.getString(key, null) ?: return
            try {
                val array = JSONArray(json)
                val filtered = JSONArray()
                for (i in 0 until array.length()) {
                    if (array.getLong(i) != uid) filtered.put(array.getLong(i))
                }
                getPrefs(context).edit().putString(key, filtered.toString()).apply()
            } catch (_: Exception) {
            }
        }
    }

    fun removePendingNotification(context: Context, email: String, uid: Long) {
        synchronized(storeLock) {
            val prefs = getPrefs(context)
            val key = "pending_notifs_${email.lowercase()}"
            val json = prefs.getString(key, null) ?: return
            try {
                val array = JSONArray(json)
                val filtered = JSONArray()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    if (obj.getLong("uid") != uid) filtered.put(obj)
                }
                getPrefs(context).edit().putString(key, filtered.toString()).apply()
            } catch (_: Exception) {
            }
        }
    }

}
