package com.example.mailclient

data class ComposePrefill(
    val to: String = "",
    val subject: String = "",
    val body: String = ""
)

sealed class Screen {
    object CheckingSavedLogin : Screen()
    object Mailbox : Screen()
    data class MessageView(val header: ImapConnector.MailHeader) : Screen()
    object FolderList : Screen()
    data class Compose(val prefill: ComposePrefill = ComposePrefill()) : Screen()
    object AccountList : Screen()
    object Settings : Screen()
    object PasswordLogin : Screen()
}
