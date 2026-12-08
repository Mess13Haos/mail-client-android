package com.example.mailclient

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage

object SmtpConnector {

    suspend fun sendMail(
        smtpHost: String,
        smtpPort: Int,
        fromEmail: String,
        password: String,
        toEmail: String,
        subject: String,
        body: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val props = Properties().apply {
                put("mail.smtp.auth", "true")
                put("mail.smtp.ssl.enable", "true")
                put("mail.smtp.host", smtpHost)
                put("mail.smtp.port", smtpPort.toString())
                put("mail.smtp.ssl.checkserveridentity", "true")
                put("mail.smtp.ssl.protocols", TlsSupport.sslProtocols)
                put("mail.smtp.connectiontimeout", "15000")
                put("mail.smtp.timeout", "15000")
                put("mail.smtp.writetimeout", "15000")
            }
            val isOAuth = password.startsWith("ya29.") || password.startsWith("1/") || password.startsWith("y0_")
            if (isOAuth) {
                props.put("mail.smtp.sasl.enable", "true")
                props.put("mail.smtp.auth.mechanisms", "XOAUTH2")
                props.put("mail.smtp.sasl.mechanisms", "XOAUTH2")
            }
            val session = Session.getInstance(props)
            val message = MimeMessage(session).apply {
                setFrom(InternetAddress(fromEmail))
                setRecipients(Message.RecipientType.TO, InternetAddress.parse(toEmail))
                setSubject(subject, "UTF-8")
                setText(body, "UTF-8")
            }

            val transport = session.getTransport("smtp")
            try {
                val authPassword = if (isOAuth) {
                    "user=$fromEmail\u0001auth=Bearer $password\u0001\u0001"
                } else {
                    password
                }
                transport.connect(smtpHost, smtpPort, fromEmail, authPassword)
                transport.sendMessage(message, message.allRecipients)
                Result.success(Unit)
            } finally {
                try { transport.close() } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
