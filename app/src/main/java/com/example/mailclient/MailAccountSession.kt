package com.example.mailclient

import android.content.Context

/**
 * Параметры аккаунта, с которыми работают экраны: один объект вместо четырёх
 * параметров (host, port, email, password) в каждой подписи.
 *
 * Пароль не хранится в состоянии Compose и не проезжает через навигацию: он
 * читается из защищённого хранилища в момент обращения к свойству.
 *
 * Хост и порты берутся из сохранённого аккаунта, пресет служит только запасным
 * вариантом. Раньше хост брали из пресета по ярлыку: для «Своего сервера» там
 * пустая строка, а при переключении аккаунта ярлык не совпадал и подставлялся
 * Gmail.
 */
class MailAccountSession(
    context: Context,
    val presetLabel: String,
    val email: String,
    val host: String,
    val port: Int,
    val smtpHost: String,
    val smtpPort: Int
) {
    private val appContext = context.applicationContext

    val password: String
        get() = CredentialStore.loadAccounts(appContext)
            .firstOrNull { it.email.equals(email, ignoreCase = true) }
            ?.password
            ?: ""

    companion object {
        fun from(context: Context, account: CredentialStore.SavedAccount): MailAccountSession {
            val preset = presetFor(account.presetLabel)
            return MailAccountSession(
                context = context,
                presetLabel = account.presetLabel,
                email = account.email,
                host = account.host.ifBlank { preset.host },
                port = if (account.port > 0) account.port else preset.port,
                smtpHost = account.smtpHost.ifBlank { preset.smtpHost },
                smtpPort = if (account.smtpPort > 0) account.smtpPort else preset.smtpPort
            )
        }

        /** Пресет по ярлыку аккаунта; для «Своего сервера» хост в нём пустой. */
        fun presetFor(label: String): ImapConnector.ServerPreset =
            ImapConnector.presets.firstOrNull {
                it.label.equals(label, ignoreCase = true) ||
                    label.startsWith(it.label, ignoreCase = true) ||
                    it.label.startsWith(label, ignoreCase = true)
            } ?: ImapConnector.presets.firstOrNull { it.label.startsWith("Свой сервер") }
                ?: ImapConnector.presets[0]
    }
}
