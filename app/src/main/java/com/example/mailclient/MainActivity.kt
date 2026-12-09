package com.example.mailclient

import android.os.Bundle
import android.content.Context
import android.content.Intent
import java.io.OutputStream
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.security.MessageDigest
import java.net.URL
import java.net.HttpURLConnection
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.BackHandler
import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.util.Log
import android.widget.Toast
import java.io.File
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
    var screen by remember { mutableStateOf<Screen>(Screen.CheckingSavedLogin) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableIntStateOf(993) }
    var smtpHost by remember { mutableStateOf("") }
    var smtpPort by remember { mutableIntStateOf(465) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var currentFolder by remember { mutableStateOf("INBOX") }
    var mailboxReloadKey by remember { mutableIntStateOf(0) }
    var savedLoginError by remember { mutableStateOf("") }
    var accountListError by remember { mutableStateOf("") }
    var isSwitchingAccount by remember { mutableStateOf(false) }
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

    fun applyAccount(
        preset: ImapConnector.ServerPreset,
        e: String,
        pass: String,
        folder: String = "INBOX"
    ) {
        host = preset.host; port = preset.port
        smtpHost = preset.smtpHost; smtpPort = preset.smtpPort
        email = e; password = pass
        currentFolder = folder
        mailboxReloadKey++
    }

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
        val oneTimeWorker = androidx.work.OneTimeWorkRequestBuilder<MailCheckWorker>().build()
        WorkManager.getInstance(context).enqueue(oneTimeWorker)

        val target = MailNotificationState.target(
            activityIntent?.getStringExtra("target_email"),
            activityIntent?.getLongExtra("target_uid", -1L) ?: -1L,
            activityIntent?.getStringExtra("target_folder")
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
            val preset = ImapConnector.presets.firstOrNull {
                it.label.equals(active.presetLabel, ignoreCase = true) ||
                active.presetLabel.startsWith(it.label, ignoreCase = true) ||
                it.label.startsWith(active.presetLabel, ignoreCase = true)
            } ?: ImapConnector.presets.firstOrNull { it.label.startsWith("Свой сервер") } ?: ImapConnector.presets[0]

            if (target != null) {
                val headerResult = ImapConnector.fetchHeaderByUid(
                    preset.host, preset.port, active.email, active.password, target.uid, target.folder
                )
                headerResult.fold(
                    onSuccess = { header ->
                        applyAccount(preset, active.email, active.password, target.folder)
                        val readResult = ImapConnector.markAsReadByUid(
                            preset.host, preset.port, active.email, active.password, target.uid, target.folder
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
                            host = preset.host, port = preset.port,
                            email = active.email, password = active.password, offset = 0,
                            folderName = target.folder
                        )
                        result.fold(
                            onSuccess = {
                                applyAccount(preset, active.email, active.password, target.folder)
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
                    host = preset.host, port = preset.port,
                    email = active.email, password = active.password, offset = 0
                )
                result.fold(
                    onSuccess = {
                        applyAccount(preset, active.email, active.password)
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
                        applyAccount(preset, e, pass)
                        screen = Screen.Mailbox
                    }
                )
                is Screen.Mailbox -> MailboxScreen(
                    host = host, port = port, email = email, password = password,
                    folderName = currentFolder,
                    reloadKey = mailboxReloadKey,
                    onOpenAccounts = { accountListError = ""; screen = Screen.AccountList },
                    onOpenSettings = { screen = Screen.Settings },
                    onOpenMessage = { header -> screen = Screen.MessageView(header) },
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
                is Screen.MessageView -> MessageScreen(
                    host = host, port = port, email = email, password = password,
                    header = current.header,
                    folderName = currentFolder,
                    onBack = { screen = Screen.Mailbox },
                    onActionDone = {
                        mailboxReloadKey++
                        screen = Screen.Mailbox
                    },
                    onReplyOrForward = { prefill -> screen = Screen.Compose(prefill) }
                )
                is Screen.FolderList -> FolderListScreen(
                    host = host, port = port, email = email, password = password,
                    onSelectFolder = { folder ->
                        currentFolder = folder
                        mailboxReloadKey++
                        screen = Screen.Mailbox
                    },
                    onBack = { screen = Screen.Mailbox }
                )
                is Screen.Compose -> ComposeScreen(
                    smtpHost = smtpHost, smtpPort = smtpPort,
                    fromEmail = email, password = password,
                    prefill = current.prefill,
                    onBack = { screen = Screen.Mailbox },
                    onSent = { screen = Screen.Mailbox }
                )
                is Screen.AccountList -> AccountListScreen(
                    accounts = CredentialStore.loadAccounts(context),
                    activeEmail = email,
                    errorText = accountListError,
                    isBusy = isSwitchingAccount,
                    onSelectAccount = { account ->
                        if (!account.email.equals(email, ignoreCase = true)) {
                            isSwitchingAccount = true
                            accountListError = ""
                            scope.launch {
                                val preset = ImapConnector.presets.firstOrNull { it.label == account.presetLabel }
                                    ?: ImapConnector.presets[0]
                                val result = ImapConnector.fetchMessages(
                                    host = preset.host, port = preset.port,
                                    email = account.email, password = account.password, offset = 0
                                )
                                isSwitchingAccount = false
                                result.fold(
                                    onSuccess = {
                                        CredentialStore.setActiveEmail(context, account.email)
                                        applyAccount(preset, account.email, account.password)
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
                        if (account.email.equals(email, ignoreCase = true)) {
                            val next = CredentialStore.getActiveAccount(context)
                            if (next == null) {
                                email = ""
                                screen = Screen.PasswordLogin
                            } else {
                                isSwitchingAccount = true
                                scope.launch {
                                    val preset = ImapConnector.presets.firstOrNull { it.label == next.presetLabel }
                                        ?: ImapConnector.presets[0]
                                    val result = ImapConnector.fetchMessages(
                                        host = preset.host, port = preset.port,
                                        email = next.email, password = next.password, offset = 0
                                    )
                                    isSwitchingAccount = false
                                    result.fold(
                                        onSuccess = { applyAccount(preset, next.email, next.password) },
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MailboxScreen(
    host: String,
    port: Int,
    email: String,
    password: String,
    folderName: String,
    reloadKey: Int,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMessage: (ImapConnector.MailHeader) -> Unit,
    onOpenFolders: () -> Unit,
    onCompose: () -> Unit
) {
    val context = LocalContext.current
    var offset by remember { mutableIntStateOf(0) }
    var totalCount by remember { mutableIntStateOf(0) }
    var messages by remember { mutableStateOf(listOf<ImapConnector.MailHeader>()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var selectedMailForMenu by remember { mutableStateOf<ImapConnector.MailHeader?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pageSize = 20

    val leftGesture = remember { ThemeStore.getLeftGesture(context) }
    val rightGesture = remember { ThemeStore.getRightGesture(context) }
    val isSpamOrTrash = ImapConnector.isTrashFolder(folderName) || ImapConnector.isSpamFolder(folderName)

    fun loadPage(newOffset: Int) {
        isLoading = true
        errorText = ""
        scope.launch {
            val result = ImapConnector.fetchMessages(
                host = host, port = port, email = email, password = password,
                offset = newOffset, limit = pageSize, folderName = folderName
            )
            isLoading = false
            result.fold(
                onSuccess = { page ->
                    messages = page.messages
                    totalCount = page.totalCount
                    offset = newOffset
                },
                onFailure = { error -> errorText = "Ошибка: ${error.message}" }
            )
        }
    }

    LaunchedEffect(folderName, reloadKey) {
        loadPage(0)
    }

    fun deleteOrTrashByUid(uid: Long) {
        scope.launch {
            isLoading = true
            val result = if (ImapConnector.isTrashFolder(folderName) || ImapConnector.isSpamFolder(folderName)) {
                ImapConnector.deleteMessageByUid(host, port, email, password, uid, folderName)
            } else {
                ImapConnector.moveToTrashByUid(host, port, email, password, uid, folderName)
            }
            isLoading = false
            result.fold(
                onSuccess = { loadPage(offset) },
                onFailure = { error -> errorText = "Ошибка: ${error.message}" }
            )
        }
    }

    fun executeGestureAction(action: ThemeStore.GestureAction, mail: ImapConnector.MailHeader) {
        when (action) {
            ThemeStore.GestureAction.DELETE -> {
                deleteOrTrashByUid(mail.uid)
            }
            ThemeStore.GestureAction.MARK_READ -> {
                scope.launch {
                    ImapConnector.markAsReadByUid(host, port, email, password, mail.uid, folderName)
                    loadPage(offset)
                }
            }
            ThemeStore.GestureAction.SPAM -> {
                scope.launch {
                    isLoading = true
                    ImapConnector.moveToSpamByUid(host, port, email, password, mail.uid, folderName)
                    loadPage(offset)
                }
            }
            ThemeStore.GestureAction.NONE -> {}
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        email,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onOpenFolders,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text(
                                "${ImapConnector.displayNameFor(folderName)} ▾",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isSpamOrTrash) {
                                IconButton(onClick = { showClearConfirm = true }) {
                                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Очистить папку")
                                }
                            }
                            IconButton(onClick = onOpenAccounts) {
                                Icon(Icons.Filled.AccountCircle, contentDescription = "Аккаунты")
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 12.dp)) {
            if (errorText.isNotEmpty()) {
                Text(errorText, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
            }

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = { loadPage(0) },
                modifier = Modifier.weight(1f)
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.uid }) { mail ->
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { dismissValue ->
                                when (dismissValue) {
                                    SwipeToDismissBoxValue.StartToEnd -> {
                                        executeGestureAction(rightGesture, mail)
                                        false
                                    }
                                    SwipeToDismissBoxValue.EndToStart -> {
                                        executeGestureAction(leftGesture, mail)
                                        false
                                    }
                                    SwipeToDismissBoxValue.Settled -> false
                                }
                            }
                        )

                        SwipeToDismissBox(
                            state = dismissState,
                            backgroundContent = {
                                val direction = dismissState.dismissDirection
                                val color = when (direction) {
                                    SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.primaryContainer
                                    SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                                    else -> Color.Transparent
                                }
                                val alignment = when (direction) {
                                    SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                    SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                                    else -> Alignment.Center
                                }
                                val actionText = when (direction) {
                                    SwipeToDismissBoxValue.StartToEnd -> rightGesture.title
                                    SwipeToDismissBoxValue.EndToStart -> leftGesture.title
                                    else -> ""
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(color, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = alignment
                                ) {
                                    if (actionText.isNotEmpty() && actionText != "Ничего") {
                                        Text(actionText, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        ) {
                            val isUnread = !mail.isSeen
                            ElevatedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onOpenMessage(mail) },
                                        onLongClick = { selectedMailForMenu = mail }
                                    ),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = if (isUnread) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    UserAvatar(mail.from, size = 40.dp)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = mail.from,
                                                fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (isUnread) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = mail.subject,
                                            maxLines = 2,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = mail.date,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val currentEnd = offset + messages.size
            Text(
                "Показаны ${if (messages.isEmpty()) 0 else offset + 1}–$currentEnd из $totalCount",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { loadPage(maxOf(0, offset - pageSize)) },
                    enabled = !isLoading && offset > 0,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
                    Text("Назад")
                }
                FilledIconButton(onClick = onCompose, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Написать письмо")
                }
                OutlinedButton(
                    onClick = { loadPage(offset + pageSize) },
                    enabled = !isLoading && currentEnd < totalCount,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Вперёд")
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }
        }
    }

    val mailForMenu = selectedMailForMenu
    if (mailForMenu != null) {
        AlertDialog(
            onDismissRequest = { selectedMailForMenu = null },
            title = { Text("Действие с письмом") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            selectedMailForMenu = null
                            scope.launch {
                                ImapConnector.markAsReadByUid(host, port, email, password, mailForMenu.uid, folderName)
                                loadPage(offset)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Пометить прочитанным")
                    }
                    TextButton(
                        onClick = {
                            selectedMailForMenu = null
                            scope.launch {
                                isLoading = true
                                ImapConnector.moveToSpamByUid(host, port, email, password, mailForMenu.uid, folderName)
                                loadPage(offset)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("В спам")
                    }
                    TextButton(
                        onClick = {
                            selectedMailForMenu = null
                            deleteOrTrashByUid(mailForMenu.uid)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Удалить", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMailForMenu = null }) { Text("Отмена") }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Очистить папку?") },
            text = { Text("Все письма в папке «${ImapConnector.displayNameFor(folderName)}» будут удалены.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    scope.launch {
                        isLoading = true
                        ImapConnector.clearFolder(host, port, email, password, folderName)
                        loadPage(0)
                    }
                }) { Text("Очистить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Отмена") }
            }
        )
    }
}


@Composable
fun SettingsScreen(
    themeMode: ThemeStore.ThemeMode,
    onThemeChanged: (ThemeStore.ThemeMode) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var leftGesture by remember { mutableStateOf(ThemeStore.getLeftGesture(context)) }
    var rightGesture by remember { mutableStateOf(ThemeStore.getRightGesture(context)) }
    var showLeftDialog by remember { mutableStateOf(false) }
    var showRightDialog by remember { mutableStateOf(false) }

    val soundUriStr = remember { mutableStateOf(ThemeStore.getNotificationSoundUri(context)) }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            ThemeStore.setNotificationSoundUri(context, uri.toString())
            soundUriStr.value = uri.toString()
            NotificationHelper.ensureChannel(context)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text("Настройки", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text("Тема оформления", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        val themeLabel = when (themeMode) {
            ThemeStore.ThemeMode.SYSTEM -> "Системная"
            ThemeStore.ThemeMode.LIGHT -> "Светлая"
            ThemeStore.ThemeMode.DARK -> "Тёмная"
        }
        val themeIcon = when (themeMode) {
            ThemeStore.ThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
            ThemeStore.ThemeMode.LIGHT -> Icons.Filled.LightMode
            ThemeStore.ThemeMode.DARK -> Icons.Filled.DarkMode
        }
        ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val next = ThemeStore.nextMode(themeMode)
                        ThemeStore.setThemeMode(context, next)
                        onThemeChanged(next)
                    }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Тема оформления", fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(themeLabel, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(themeIcon, contentDescription = themeLabel, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text("Жесты", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showLeftDialog = true }.padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Жест влево")
                    Text(leftGesture.title, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showRightDialog = true }.padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Жест вправо")
                    Text(rightGesture.title, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text("Звук уведомления", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (soundUriStr.value.isBlank()) "Звук по умолчанию" else "Выбран кастомный аудиофайл",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Выбрать файл")
                    }
                    if (soundUriStr.value.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                ThemeStore.setNotificationSoundUri(context, "")
                                soundUriStr.value = ""
                                NotificationHelper.ensureChannel(context)
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Сбросить")
                        }
                    }
                }
            }
        }
    }

    if (showLeftDialog) {
        AlertDialog(
            onDismissRequest = { showLeftDialog = false },
            title = { Text("Жест влево") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ThemeStore.GestureAction.values().forEach { action ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    leftGesture = action
                                    ThemeStore.setLeftGesture(context, action)
                                    showLeftDialog = false
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = leftGesture == action, onClick = {
                                leftGesture = action
                                ThemeStore.setLeftGesture(context, action)
                                showLeftDialog = false
                            })
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(action.title)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLeftDialog = false }) { Text("Закрыть") }
            }
        )
    }

    if (showRightDialog) {
        AlertDialog(
            onDismissRequest = { showRightDialog = false },
            title = { Text("Жест вправо") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ThemeStore.GestureAction.values().forEach { action ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    rightGesture = action
                                    ThemeStore.setRightGesture(context, action)
                                    showRightDialog = false
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = rightGesture == action, onClick = {
                                rightGesture = action
                                ThemeStore.setRightGesture(context, action)
                                showRightDialog = false
                            })
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(action.title)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRightDialog = false }) { Text("Закрыть") }
            }
        )
    }
}