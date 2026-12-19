package com.example.mailclient

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val incomingIntent = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingIntent.value = intent
        enableEdgeToEdge()
        setContent { AppRoot(incomingIntent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingIntent.value = intent
    }
}

@Composable
fun AppRoot(incomingIntent: kotlinx.coroutines.flow.StateFlow<Intent?>) {
    val context = LocalContext.current
    val activityIntent by incomingIntent.collectAsState()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val workRequest = PeriodicWorkRequestBuilder<MailCheckWorker>(
            MailNotificationState.CHECK_INTERVAL_MINUTES, TimeUnit.MINUTES
        ).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            ImapIdleService.PERIODIC_WORK_NAME,
            androidx.work.ExistingPeriodicWorkPolicy.UPDATE,
            workRequest
        )
        if (CredentialStore.loadAccounts(context).isNotEmpty()) {
            try {
                ImapIdleService.start(context)
            } catch (e: Exception) {
                com.example.mailclient.MailLogger.e(context, "MainActivity", "Cannot start idle foreground service", e)
            }
        }
    }
    val viewModel: MailViewModel = viewModel()
    var screen by viewModel::screen
    var session by viewModel::session
    var currentFolder by viewModel::currentFolder
    var mailboxReloadKey by viewModel::mailboxReloadKey
    var savedLoginError by viewModel::savedLoginError
    var accountListError by viewModel::accountListError
    var isSwitchingAccount by viewModel::isSwitchingAccount
    var updateInfo by remember { mutableStateOf<UpdateChecker.ReleaseInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var themeMode by remember { mutableStateOf(ThemeStore.getThemeMode(context)) }
    val scope = rememberCoroutineScope()

    val useDarkTheme = when (themeMode) {
        ThemeStore.ThemeMode.LIGHT -> false
        ThemeStore.ThemeMode.DARK -> true
        ThemeStore.ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (useDarkTheme) darkColorScheme() else lightColorScheme()

    LaunchedEffect(Unit) {
        val result = UpdateChecker.checkForUpdate(BuildConfig.VERSION_NAME)
        result.onSuccess { info ->
            if (info != null) {
                updateInfo = info
                showUpdateDialog = true
            }
        }
    }

    LaunchedEffect(activityIntent) {
        // LaunchedEffect перезапускается после поворота экрана, а состояние теперь живёт
        // в ViewModel: повторный вход по тому же запуску приложения не делаем, интент же
        // от уведомления — явное действие пользователя, его обрабатываем всегда.
        if (!viewModel.shouldRunStartup(activityIntent)) return@LaunchedEffect
        viewModel.startupHandled = true

        val oneTimeWorker = androidx.work.OneTimeWorkRequestBuilder<MailCheckWorker>().build()
        WorkManager.getInstance(context).enqueue(oneTimeWorker)

        val target = MailNotificationState.target(
            activityIntent?.getStringExtra(NotificationHelper.EXTRA_TARGET_EMAIL),
            activityIntent?.getLongExtra(NotificationHelper.EXTRA_TARGET_UID, -1L) ?: -1L,
            activityIntent?.getStringExtra(NotificationHelper.EXTRA_TARGET_FOLDER)
        )

        val active = if (target != null) {
            CredentialStore.setActiveEmail(context, target.email)
            CredentialStore.getActiveAccount(context)
        } else {
            CredentialStore.getActiveAccount(context)
        }

        if (active == null) {
            screen = Screen.PasswordLogin
        } else {
            val activeSession = MailAccountSession.from(context, active)

            if (target != null) {
                val headerResult = ImapConnector.fetchHeaderByUid(
                    activeSession.host, activeSession.port, activeSession.email, activeSession.password, target.uid, target.folder
                )
                headerResult.fold(
                    onSuccess = { header ->
                        viewModel.applySession(activeSession, target.folder)
                        val readResult = ImapConnector.markAsReadByUid(
                            activeSession.host, activeSession.port, activeSession.email, activeSession.password, target.uid, target.folder
                        )
                        if (readResult.isSuccess) {
                            NotificationHelper.dismissNotification(context, active.email, target.uid)
                        } else {
                            Toast.makeText(
                                context,
                                "Не удалось отметить письмо прочитанным: ${readResult.exceptionOrNull()?.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        screen = Screen.MessageView(header)
                    },
                    onFailure = {
                        val result = ImapConnector.fetchMessages(
                            host = activeSession.host, port = activeSession.port,
                            email = activeSession.email, password = activeSession.password,
                            offset = 0, folderName = target.folder
                        )
                        result.fold(
                            onSuccess = {
                                viewModel.applySession(activeSession, target.folder)
                                screen = Screen.Mailbox
                            },
                            onFailure = {
                                savedLoginError = "Не удалось войти в ${active.email}: ${it.message}"
                                screen = Screen.AccountList
                            }
                        )
                    }
                )
            } else {
                val result = ImapConnector.fetchMessages(
                    host = activeSession.host, port = activeSession.port,
                    email = activeSession.email, password = activeSession.password, offset = 0
                )
                result.fold(
                    onSuccess = {
                        viewModel.applySession(activeSession)
                        screen = Screen.Mailbox
                    },
                    onFailure = {
                        savedLoginError = "Не удалось войти в ${active.email}: ${it.message}"
                        screen = Screen.AccountList
                    }
                )
            }
        }
    }

    BackHandler(enabled = screen !is Screen.Mailbox && screen !is Screen.CheckingSavedLogin) {
        when (val current = screen) {
            is Screen.MessageView -> screen = Screen.Mailbox
            is Screen.FolderList -> screen = Screen.Mailbox
            is Screen.Compose -> screen = Screen.Mailbox
            is Screen.AccountList -> screen = Screen.Mailbox
            is Screen.Settings -> screen = Screen.Mailbox
            is Screen.PasswordLogin -> screen = Screen.AccountList
            else -> {}
        }
    }

    val currentSession = session
    MaterialTheme(colorScheme = colorScheme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            when (val current = screen) {
                is Screen.CheckingSavedLogin -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Проверка сохранённого входа...")
                    }
                }

                is Screen.PasswordLogin -> PasswordLoginScreen(
                    initialError = savedLoginError,
                    onBack = { screen = if (CredentialStore.loadAccounts(context).isEmpty()) Screen.PasswordLogin else Screen.AccountList },
                    onLoginSuccess = { preset, e, pass ->
                        CredentialStore.addOrUpdateAccount(
                            context = context,
                            presetLabel = preset.label,
                            email = e,
                            password = pass,
                            host = preset.host,
                            port = preset.port,
                            smtpHost = preset.smtpHost,
                            smtpPort = preset.smtpPort
                        )
                        try {
                            ImapIdleService.start(context)
                        } catch (e: Exception) {
                            com.example.mailclient.MailLogger.e(context, "MainActivity", "Cannot start idle foreground service after login", e)
                        }
                        viewModel.applySession(
                            MailAccountSession(
                                context = context,
                                presetLabel = preset.label,
                                email = e,
                                host = preset.host,
                                port = preset.port,
                                smtpHost = preset.smtpHost,
                                smtpPort = preset.smtpPort
                            )
                        )
                        screen = Screen.Mailbox
                    }
                )
                is Screen.Mailbox -> if (currentSession != null) MailboxScreen(
                    session = currentSession,
                    folderName = currentFolder,
                    reloadKey = mailboxReloadKey,
                    onOpenAccounts = { accountListError = ""; screen = Screen.AccountList },
                    onOpenSettings = { screen = Screen.Settings },
                    onOpenMessage = { header ->
                        // Открытие письма = прочтение: флаг \Seen отправляем на сервер
                        // сразу, не дожидаясь выхода из письма.
                        if (!header.isSeen) {
                            scope.launch {
                                val readResult = ImapConnector.markAsReadByUid(
                                    currentSession.host, currentSession.port, currentSession.email,
                                    currentSession.password, header.uid, currentFolder
                                )
                                readResult.onFailure { error ->
                                    MailLogger.w(
                                        context, "MainActivity",
                                        "Cannot mark message read (uid=${header.uid}, folder=$currentFolder)", error
                                    )
                                }
                            }
                        }
                        screen = Screen.MessageView(header)
                    },
                    onOpenFolders = { screen = Screen.FolderList },
                    onCompose = { screen = Screen.Compose() }
                )
                is Screen.Settings -> SettingsScreen(
                    themeMode = themeMode,
                    onThemeChanged = { newMode ->
                        themeMode = newMode
                        ThemeStore.setThemeMode(context, newMode)
                    },
                    onBack = { screen = Screen.Mailbox }
                )
                is Screen.MessageView -> if (currentSession != null) MessageScreen(
                    session = currentSession,
                    header = current.header,
                    folderName = currentFolder,
                    onBack = { screen = Screen.Mailbox },
                    onActionDone = {
                        viewModel.reloadMailbox()
                        screen = Screen.Mailbox
                    },
                    onReplyOrForward = { prefill -> screen = Screen.Compose(prefill) }
                )
                is Screen.FolderList -> if (currentSession != null) FolderListScreen(
                    session = currentSession,
                    onSelectFolder = { folder ->
                        viewModel.openFolder(folder)
                        screen = Screen.Mailbox
                    },
                    onBack = { screen = Screen.Mailbox }
                )
                is Screen.Compose -> if (currentSession != null) ComposeScreen(
                    session = currentSession,
                    prefill = current.prefill,
                    onBack = { screen = Screen.Mailbox },
                    onSent = { screen = Screen.Mailbox }
                )
                is Screen.AccountList -> AccountListScreen(
                    accounts = CredentialStore.loadAccounts(context),
                    activeEmail = currentSession?.email ?: "",
                    errorText = accountListError,
                    isBusy = isSwitchingAccount,
                    onSelectAccount = { account ->
                        if (!account.email.equals(session?.email, ignoreCase = true)) {
                            isSwitchingAccount = true
                            accountListError = ""
                            scope.launch {
                                val nextSession = MailAccountSession.from(context, account)
                                val result = ImapConnector.fetchMessages(
                                    host = nextSession.host, port = nextSession.port,
                                    email = nextSession.email, password = nextSession.password, offset = 0
                                )
                                isSwitchingAccount = false
                                result.fold(
                                    onSuccess = {
                                        CredentialStore.setActiveEmail(context, account.email)
                                        viewModel.applySession(nextSession)
                                        screen = Screen.Mailbox
                                    },
                                    onFailure = {
                                        accountListError = "Не удалось войти в ${account.email}: ${it.message}"
                                    }
                                )
                            }
                        } else {
                            screen = Screen.Mailbox
                        }
                    },
                    onAddAccount = { screen = Screen.PasswordLogin },
                    onRemoveAccount = { account ->
                        CredentialStore.removeAccount(context, account.email)
                        if (account.email.equals(session?.email, ignoreCase = true)) {
                            val next = CredentialStore.getActiveAccount(context)
                            if (next == null) {
                                session = null
                                screen = Screen.PasswordLogin
                            } else {
                                isSwitchingAccount = true
                                scope.launch {
                                    val nextSession = MailAccountSession.from(context, next)
                                    val result = ImapConnector.fetchMessages(
                                        host = nextSession.host, port = nextSession.port,
                                        email = nextSession.email, password = nextSession.password, offset = 0
                                    )
                                    isSwitchingAccount = false
                                    result.fold(
                                        onSuccess = { viewModel.applySession(nextSession) },
                                        onFailure = { accountListError = "Не удалось войти в ${next.email}: ${it.message}" }
                                    )
                                }
                            }
                        }
                    },
                    onOpenSettings = { screen = Screen.Settings },
                    onBack = { screen = Screen.Mailbox }
                )
            }

            if (showUpdateDialog && updateInfo != null) {
                val info = updateInfo!!
                AlertDialog(
                    onDismissRequest = { showUpdateDialog = false },
                    title = { Text("Доступно обновление ${info.version}") },
                    text = {
                        Column {
                            if (info.notes.isNotBlank()) {
                                Text(info.notes)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showUpdateDialog = false
                                UpdateChecker.downloadAndInstall(context, info.downloadUrl) {}
                            }
                        ) { Text("Скачать и установить") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showUpdateDialog = false }) {
                            Text("Позже")
                        }
                    }
                )
            }
        }
    }
}

