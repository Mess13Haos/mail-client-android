package com.example.mailclient

import android.content.Context
import android.webkit.WebView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import androidx.compose.foundation.horizontalScroll
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.File

@Composable
internal fun CompactActionButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isDestructive: Boolean = false
) {
    val color = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        isDestructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
fun MessageScreen(
    session: MailAccountSession,
    header: ImapConnector.MailHeader,
    folderName: String,
    onBack: () -> Unit,
    onActionDone: () -> Unit,
    onReplyOrForward: (ComposePrefill) -> Unit
) {
    val host = session.host
    val port = session.port
    val email = session.email
    var body by remember { mutableStateOf(ImapConnector.MailBody("", "")) }
    var showPlainText by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf("") }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var folderOptions by remember { mutableStateOf(listOf<String>()) }
    var pendingAction by remember { mutableStateOf(PendingAction.NONE) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(errorText) {
        if (errorText.isNotEmpty()) {
            Toast.makeText(context, errorText, Toast.LENGTH_LONG).show()
        }
    }

    val isBusy = pendingAction != PendingAction.NONE

    LaunchedEffect(header.uid) {
        val result = ImapConnector.fetchMessageBodyByUid(
            host = host, port = port, email = email, password = session.password,
            uid = header.uid, folderName = folderName
        )
        isLoading = false
        result.fold(
            onSuccess = { body = it },
            onFailure = { errorText = "Ошибка: ${it.describeForUser()}" }
        )
    }

    fun quotedOriginal(): String {
        return "\n\n\n---------- Исходное письмо ----------\n" +
                "От: ${header.from}\n" +
                "Дата: ${header.date}\n" +
                "Тема: ${header.subject}\n\n" +
                body.plainText
    }

    fun runDelete() {
        pendingAction = PendingAction.DELETE
        scope.launch {
            val result = if (ImapConnector.isTrashFolder(folderName)) {
                ImapConnector.deleteMessageByUid(host, port, email, session.password, header.uid, folderName)
            } else {
                ImapConnector.moveToTrashByUid(host, port, email, session.password, header.uid, folderName)
            }
            pendingAction = PendingAction.NONE
            result.fold(
                onSuccess = { onActionDone() },
                onFailure = { error ->
                    // Письма уже нет в папке (например, повторное нажатие после
                    // успешного удаления). Оставаться в его экране бессмысленно —
                    // показываем список писем той же папки.
                    if (error.isMessageMissing()) {
                        onActionDone()
                    } else {
                        errorText = "Ошибка удаления: ${error.describeForUser()}"
                    }
                }
            )
        }
    }

    fun runRestore() {
        pendingAction = PendingAction.RESTORE
        scope.launch {
            val result = ImapConnector.restoreFromTrashByUid(host, port, email, session.password, header.uid, folderName)
            pendingAction = PendingAction.NONE
            result.fold(
                onSuccess = { onActionDone() },
                onFailure = { error ->
                    if (error.isMessageMissing()) {
                        onActionDone()
                    } else {
                        errorText = "Ошибка восстановления: ${error.describeForUser()}"
                    }
                }
            )
        }
    }

    fun runSpam() {
        pendingAction = PendingAction.SPAM
        scope.launch {
            val result = ImapConnector.moveToSpamByUid(host, port, email, session.password, header.uid, folderName)
            pendingAction = PendingAction.NONE
            result.fold(
                onSuccess = { onActionDone() },
                onFailure = { error ->
                    if (error.isMessageMissing()) {
                        onActionDone()
                    } else {
                        errorText = "Ошибка: ${error.describeForUser()}"
                    }
                }
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(32.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text("Письмо", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactActionButton(
                text = "Ответить",
                enabled = !isBusy && !isLoading,
                onClick = {
                    onReplyOrForward(
                        ComposePrefill(
                            to = ImapConnector.extractEmailAddress(header.from),
                            subject = if (header.subject.startsWith("Re:", ignoreCase = true))
                                header.subject else "Re: ${header.subject}",
                            body = quotedOriginal()
                        )
                    )
                }
            )

            CompactActionButton(
                text = "Переслать",
                enabled = !isBusy && !isLoading,
                onClick = {
                    onReplyOrForward(
                        ComposePrefill(
                            to = "",
                            subject = if (header.subject.startsWith("Fwd:", ignoreCase = true))
                                header.subject else "Fwd: ${header.subject}",
                            body = quotedOriginal()
                        )
                    )
                }
            )

            if (ImapConnector.isTrashFolder(folderName)) {
                CompactActionButton(
                    text = "Удалить насовсем",
                    enabled = !isBusy,
                    isDestructive = true,
                    onClick = { showDeleteConfirm = true }
                )
                CompactActionButton(
                    text = if (pendingAction == PendingAction.RESTORE) "..." else "Восстановить",
                    enabled = !isBusy,
                    onClick = { runRestore() }
                )
            } else {
                CompactActionButton(
                    text = "Переместить",
                    enabled = !isBusy,
                    onClick = {
                        showMoveDialog = true
                        pendingAction = PendingAction.MOVE
                        scope.launch {
                            val result = ImapConnector.listFolders(host, port, email, session.password)
                            pendingAction = PendingAction.NONE
                            result.fold(
                                onSuccess = { folders -> folderOptions = folders.filter { it != folderName } },
                                onFailure = { errorText = "Ошибка получения папок: ${it.describeForUser()}" }
                            )
                        }
                    }
                )

                CompactActionButton(
                    text = "Удалить",
                    enabled = !isBusy,
                    isDestructive = true,
                    onClick = { showDeleteConfirm = true }
                )

                if (!ImapConnector.isSpamFolder(folderName)) {
                    CompactActionButton(
                        text = if (pendingAction == PendingAction.SPAM) "..." else "СПАМ",
                        enabled = !isBusy,
                        onClick = { runSpam() }
                    )
                }
            }

            CompactActionButton(
                text = if (showPlainText) "Как HTML" else "Как текст",
                enabled = !isLoading,
                onClick = { showPlainText = !showPlainText }
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(header.subject, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Text("От: ${header.from} · ${header.date}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }

        if (body.attachments.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("Вложения (${body.attachments.size}):", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                body.attachments.forEach { att ->
                    var isDownloading by remember { mutableStateOf(false) }
                    ElevatedButton(
                        onClick = {
                            isDownloading = true
                            scope.launch {
                                val result = ImapConnector.downloadAttachmentByUid(host, port, email, session.password, header.uid, folderName, att.index)
                                isDownloading = false
                                result.fold(
                                    onSuccess = { (fileName, bytes) ->
                                        val saved = saveAttachmentToDownloads(context, fileName, bytes)
                                        if (saved) {
                                            Toast.makeText(context, "Сохранено в Загрузки: $fileName", Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(context, "Ошибка сохранения файла", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onFailure = { err ->
                                        Toast.makeText(context, "Ошибка скачивания: ${err.message}", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        },
                        enabled = !isDownloading,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isDownloading) "Скачивание..." else att.fileName, maxLines = 1)
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        if (isLoading || pendingAction != PendingAction.NONE) {
            Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        if (errorText.isNotEmpty()) {
            Text(errorText, color = MaterialTheme.colorScheme.error)
        }

        if (showPlainText) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(body.plainText)
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = false
                        settings.loadsImagesAutomatically = true
                        settings.domStorageEnabled = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                    }
                },
                update = { webView ->
                    webView.loadDataWithBaseURL(null, body.displayHtml, "text/html", "UTF-8", null)
                },
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
    }

    if (showDeleteConfirm) {
        val isPermanent = ImapConnector.isTrashFolder(folderName)
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(if (isPermanent) "Удалить письмо навсегда?" else "Переместить в корзину?") },
            text = {
                Text(if (isPermanent) "Это действие нельзя отменить." else "Письмо можно будет восстановить из корзины.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    runDelete()
                }) { Text(if (isPermanent) "Удалить навсегда" else "Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Отмена") }
            }
        )
    }

    if (showMoveDialog) {
        AlertDialog(
            onDismissRequest = { if (!isBusy) showMoveDialog = false },
            title = { Text("Переместить в папку") },
            text = {
                if (folderOptions.isEmpty()) {
                    CircularProgressIndicator()
                } else {
                    Column {
                        folderOptions.forEach { folder ->
                            TextButton(
                                onClick = {
                                    pendingAction = PendingAction.MOVE
                                    scope.launch {
                                        val result = ImapConnector.moveMessageByUid(
                                            host = host, port = port, email = email, password = session.password,
                                            uid = header.uid, fromFolder = folderName, toFolder = folder
                                        )
                                        pendingAction = PendingAction.NONE
                                        showMoveDialog = false
                                        result.fold(
                                            onSuccess = { onActionDone() },
                                            onFailure = { error ->
                                                if (error.isMessageMissing()) {
                                                    onActionDone()
                                                } else {
                                                    errorText = "Ошибка перемещения: ${error.describeForUser()}"
                                                }
                                            }
                                        )
                                    }
                                },
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(ImapConnector.displayNameFor(folder))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveDialog = false }, enabled = !isBusy) {
                    Text("Отмена")
                }
            }
        )
    }
}

private fun saveAttachmentToDownloads(context: Context, fileName: String, bytes: ByteArray): Boolean {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val contentValues = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, getMimeTypeForFile(fileName))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(bytes)
                }
                contentValues.clear()
                contentValues.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
                true
            } else false
        } else {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            downloadsDir.mkdirs()
            val file = File(downloadsDir, fileName)
            file.writeBytes(bytes)
            true
        }
    } catch (e: Exception) {
        false
    }
}

private fun getMimeTypeForFile(fileName: String): String {
    val extension = MimeTypeMap.getFileExtensionFromUrl(fileName)
    if (extension != null) {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
        if (mime != null) return mime
    }
    return "application/octet-stream"
}
