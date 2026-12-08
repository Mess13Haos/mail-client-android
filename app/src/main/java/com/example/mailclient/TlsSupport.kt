package com.example.mailclient

import android.os.Build

/**
 * Список TLS-протоколов для JavaMail.
 *
 * TLS 1.3 есть в Android только с API 29. Требовать его жёстко нельзя: на API 25
 * (например Samsung SM-J320F) провайдер о нём не знает, и рукопожатие падает,
 * поэтому протоколы подбираются по версии системы.
 */
object TlsSupport {
    private const val SDK_TLS_13 = Build.VERSION_CODES.Q

    val sslProtocols: String
        get() = sslProtocolsFor(Build.VERSION.SDK_INT)

    fun sslProtocolsFor(sdkInt: Int): String =
        if (sdkInt >= SDK_TLS_13) "TLSv1.3 TLSv1.2" else "TLSv1.2"
}
