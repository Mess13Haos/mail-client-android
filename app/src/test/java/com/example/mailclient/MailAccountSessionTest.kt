package com.example.mailclient

import android.content.Context
import android.content.ContextWrapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class MailAccountSessionTest {

    /** Контекст без Android-рантайма: у сессии используется только applicationContext. */
    class TestContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private val context = TestContext()

    private fun account(
        presetLabel: String,
        host: String,
        port: Int = 993,
        smtpHost: String = "",
        smtpPort: Int = 465
    ) = CredentialStore.SavedAccount(
        presetLabel = presetLabel,
        email = "user@example.com",
        password = "ignored",
        host = host,
        port = port,
        smtpHost = smtpHost,
        smtpPort = smtpPort
    )

    @Test
    fun `saved host wins over preset so custom servers keep their own address`() {
        val session = MailAccountSession.from(
            context,
            account(
                "Свой сервер...",
                host = "mail.example.org",
                port = 995,
                smtpHost = "smtp.example.org",
                smtpPort = 587
            )
        )

        assertEquals("mail.example.org", session.host)
        assertEquals(995, session.port)
        assertEquals("smtp.example.org", session.smtpHost)
        assertEquals(587, session.smtpPort)
    }

    @Test
    fun `custom server account never falls back to gmail`() {
        // Раньше при переключении аккаунта пресет искался по точному ярлыку и при
        // промахе возвращался presets[0], то есть Gmail: подключение шло на чужой хост.
        val session = MailAccountSession.from(context, account("Свой сервер (работа)", host = ""))

        assertNotEquals("imap.gmail.com", session.host)
    }

    @Test
    fun `preset supplies address for old accounts saved without host`() {
        val session = MailAccountSession.from(context, account("Yandex", host = "", port = 0))

        assertEquals("imap.yandex.ru", session.host)
        assertEquals(993, session.port)
        assertEquals("smtp.yandex.ru", session.smtpHost)
    }

    @Test
    fun `presetFor matches provider by label prefix`() {
        assertEquals("imap.mail.ru", MailAccountSession.presetFor("Mail.ru").host)
        assertEquals("imap.mail.ru", MailAccountSession.presetFor("Mail.ru (личный)").host)
        assertEquals(993, MailAccountSession.presetFor("Gmail").port)
    }
}
