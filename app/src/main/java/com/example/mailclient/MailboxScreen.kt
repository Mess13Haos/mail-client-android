package com.example.mailclient

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MailboxScreen(
    session: MailAccountSession,
    folderName: String,
    reloadKey: Int,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMessage: (ImapConnector.MailHeader) -> Unit,
    onOpenFolders: () -> Unit,
    onCompose: () -> Unit
) {
    val context = LocalContext.current
    val host = session.host
    val port = session.port
    val email = session.email
    var offset by remember { mutableIntStateOf(0) }
    var totalCount by remember { mutableIntStateOf(0) }
    var messages by remember { mutableStateOf(listOf<ImapConnector.MailHeader>()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedUids by remember { mutableStateOf(setOf<Long>()) }
    var showBulkMoveDialog by remember { mutableStateOf(false) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var folderOptions by remember { mutableStateOf<List<String>>(emptyList()) }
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
                host = host, port = port, email = email, password = session.password,
                offset = newOffset, limit = pageSize, folderName = folderName
            )
            isLoading = false
            result.fold(
                onSuccess = { page ->
                    messages = page.messages
                    totalCount = page.totalCount
                    offset = newOffset
                },
                onFailure = { error -> errorText = "Ошибка: ${error.describeForUser()}" }
            )
        }
    }


    fun exitSelectionMode() {
        selectionMode = false
        selectedUids = emptySet()
    }

    fun toggleSelection(uid: Long) {
        selectedUids = if (uid in selectedUids) selectedUids - uid else selectedUids + uid
        if (selectedUids.isEmpty()) {
            selectionMode = false
        }
    }

    fun openBulkMoveDialog() {
        folderOptions = emptyList()
        showBulkMoveDialog = true
        scope.launch {
            val result = ImapConnector.listFolders(host, port, email, session.password)
            result.fold(
                onSuccess = { folders -> folderOptions = folders.filter { it != folderName } },
                onFailure = { error -> errorText = "Ошибка получения папок: ${error.describeForUser()}" }
            )
        }
    }

    fun runBulkAction(action: BulkAction, toFolder: String? = null) {
        val uids = selectedUids.toList()
        if (uids.isEmpty()) return
        scope.launch {
            isLoading = true
            val result = when (action) {
                BulkAction.READ -> ImapConnector.markAsReadByUids(
                    host, port, email, session.password, uids, folderName
                )
                BulkAction.SPAM -> ImapConnector.moveToSpamByUids(
                    host, port, email, session.password, uids, folderName
                )
                BulkAction.DELETE -> if (isSpamOrTrash) {
                    ImapConnector.deleteMessagesByUids(host, port, email, session.password, uids, folderName)
                } else {
                    ImapConnector.moveToTrashByUids(host, port, email, session.password, uids, folderName)
                }
                BulkAction.MOVE -> {
                    val target = toFolder
                    if (target == null) {
                        isLoading = false
                        return@launch
                    }
                    ImapConnector.moveMessagesByUids(
                        host, port, email, session.password, uids, folderName, target
                    )
                }
            }
            isLoading = false
            result.fold(
                onSuccess = { outcome ->
                    if (outcome.failedCount > 0) {
                        errorText = "Не обработано писем: ${outcome.failedCount} из ${outcome.requested}"
                    }
                    exitSelectionMode()
                    loadPage(0)
                },
                onFailure = { error -> errorText = "Ошибка: ${error.describeForUser()}" }
            )
        }
    }

    LaunchedEffect(folderName, reloadKey) {
        exitSelectionMode()
        loadPage(0)
    }

    fun deleteOrTrashByUid(uid: Long) {
        scope.launch {
            isLoading = true
            val result = if (ImapConnector.isTrashFolder(folderName) || ImapConnector.isSpamFolder(folderName)) {
                ImapConnector.deleteMessageByUid(host, port, email, session.password, uid, folderName)
            } else {
                ImapConnector.moveToTrashByUid(host, port, email, session.password, uid, folderName)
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
                    ImapConnector.markAsReadByUid(host, port, email, session.password, mail.uid, folderName)
                    loadPage(offset)
                }
            }
            ThemeStore.GestureAction.SPAM -> {
                scope.launch {
                    isLoading = true
                    ImapConnector.moveToSpamByUid(host, port, email, session.password, mail.uid, folderName)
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
                if (selectionMode) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            "Выбрано: ${selectedUids.size}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { exitSelectionMode() },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text("Отменить")
                            }
                            IconButton(onClick = { selectedUids = messages.map { it.uid }.toSet() }) {
                                Icon(Icons.Filled.SelectAll, contentDescription = "Выбрать все")
                            }
                        }
                    }
                    return@Surface
                }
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
                                if (selectionMode) return@rememberSwipeToDismissBoxState false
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
                            val isSelected = mail.uid in selectedUids
                            ElevatedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            if (selectionMode) {
                                                toggleSelection(mail.uid)
                                            } else {
                                                onOpenMessage(mail)
                                            }
                                        },
                                        onLongClick = {
                                            selectionMode = true
                                            selectedUids = selectedUids + mail.uid
                                        }
                                    ),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = when {
                                        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        isUnread -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                        else -> MaterialTheme.colorScheme.surface
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    if (selectionMode) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { toggleSelection(mail.uid) }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                    }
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

            if (selectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 4.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactActionButton(
                        text = "Прочитано",
                        enabled = !isLoading,
                        onClick = { runBulkAction(BulkAction.READ) }
                    )
                    if (!ImapConnector.isSpamFolder(folderName)) {
                        CompactActionButton(
                            text = "В спам",
                            enabled = !isLoading,
                            onClick = { runBulkAction(BulkAction.SPAM) }
                        )
                    }
                    CompactActionButton(
                        text = "Переместить",
                        enabled = !isLoading,
                        onClick = { openBulkMoveDialog() }
                    )
                    CompactActionButton(
                        text = "Удалить",
                        enabled = !isLoading,
                        isDestructive = true,
                        onClick = { showBulkDeleteConfirm = true }
                    )
                }
            } else {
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
    }

    if (showBulkMoveDialog) {
        AlertDialog(
            onDismissRequest = { if (!isLoading) showBulkMoveDialog = false },
            title = { Text("Переместить выбранные письма") },
            text = {
                Column {
                    Text("Выбрано писем: ${selectedUids.size}")
                    Spacer(modifier = Modifier.height(8.dp))
                    if (folderOptions.isEmpty()) {
                        CircularProgressIndicator()
                    } else {
                        folderOptions.forEach { folder ->
                            TextButton(
                                onClick = {
                                    showBulkMoveDialog = false
                                    runBulkAction(BulkAction.MOVE, folder)
                                },
                                enabled = !isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(ImapConnector.displayNameFor(folder))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBulkMoveDialog = false }, enabled = !isLoading) {
                    Text("Отмена")
                }
            }
        )
    }

    if (showBulkDeleteConfirm) {
        val isPermanent = isSpamOrTrash
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = {
                Text(if (isPermanent) "Удалить навсегда?" else "Переместить в корзину?")
            },
            text = {
                Text(
                    if (isPermanent) {
                        "Выбранные письма (${selectedUids.size}) будут удалены безвозвратно."
                    } else {
                        "Выбранные письма (${selectedUids.size}) можно будет восстановить из корзины."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBulkDeleteConfirm = false
                    runBulkAction(BulkAction.DELETE)
                }) {
                    Text(
                        if (isPermanent) "Удалить навсегда" else "Удалить",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text("Отмена") }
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
                        ImapConnector.clearFolder(host, port, email, session.password, folderName)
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

/**
 * Действия над выбранными письмами. Перемещение требует целевую папку,
 * поэтому передаётся отдельным аргументом, а не хранится в enum.
 */
internal enum class BulkAction {
    READ, SPAM, DELETE, MOVE
}
