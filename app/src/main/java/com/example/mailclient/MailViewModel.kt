package com.example.mailclient

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel

/**
 * Навигация, активная сессия и состояние ящика живут здесь, а не в remember().
 *
 * Пока всё лежало в remember, любой поворот экрана сбрасывал приложение на
 * «Проверка сохранённого входа...»: показывался спиннер, заново шёл полный
 * IMAP-логин и повторная загрузка списка писем, а открытое письмо терялось.
 */
class MailViewModel(application: Application) : AndroidViewModel(application) {

    var screen by mutableStateOf<Screen>(Screen.CheckingSavedLogin)
    var session by mutableStateOf<MailAccountSession?>(null)
    var currentFolder by mutableStateOf("INBOX")
    var mailboxReloadKey by mutableIntStateOf(0)
    var savedLoginError by mutableStateOf("")
    var accountListError by mutableStateOf("")
    var isSwitchingAccount by mutableStateOf(false)

    /**
     * LaunchedEffect стартового входа перезапускается после поворота экрана.
     * Повторный вход по тому же запуску приложения не нужен, а интент от
     * уведомления — явное действие пользователя, его обрабатываем всегда.
     */
    var startupHandled by mutableStateOf(false)

    fun applySession(next: MailAccountSession, folder: String = "INBOX") {
        session = next
        currentFolder = folder
        mailboxReloadKey++
    }

    fun openFolder(folder: String) {
        currentFolder = folder
        mailboxReloadKey++
    }

    fun reloadMailbox() {
        mailboxReloadKey++
    }

    fun shouldRunStartup(intent: Intent?): Boolean =
        !startupHandled || intent?.hasExtra(NotificationHelper.EXTRA_TARGET_EMAIL) == true
}
