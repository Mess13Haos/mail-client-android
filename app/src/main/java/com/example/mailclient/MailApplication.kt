package com.example.mailclient

import android.app.Application
import android.content.Context

/**
 * Application-класс MailClient.
 * Инициализирует файловое логирование и перехватчик крашей при старте приложения.
 */
class MailApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Инициализируем файловое логгирование (пишет во внутреннее хранилище приложения)
        MailLogger.init(this)

        // Устанавливаем перехватчик необработанных исключений (краши пишутся в отдельный файл)
        CrashHandler.install(this)

        MailLogger.i(this, "MailApplication", "Приложение запущено (Application.onCreate)")
    }

    companion object {
        var appContext: Context? = null
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        appContext = base
    }

    fun getAppContext(): Context? = appContext
}
