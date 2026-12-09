package com.example.mailclient

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun FolderListScreen(
    session: MailAccountSession,
    onSelectFolder: (String) -> Unit,
    onBack: () -> Unit
) {
    val host = session.host
    val port = session.port
    val email = session.email
    var folders by remember { mutableStateOf(listOf<String>()) }
    var folderCounts by remember { mutableStateOf(mapOf<String, Pair<Int, Int>>()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val result = ImapConnector.listFolders(host, port, email, session.password)
        isLoading = false
        result.fold(
            onSuccess = { list ->
                folders = list
                val batchRes = ImapConnector.fetchFolderCountsBatch(host, port, email, session.password, list)
                folderCounts = batchRes.getOrDefault(emptyMap())
            },
            onFailure = { errorText = "Ошибка: ${it.message}" }
        )
    }

    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text("Папки", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        if (errorText.isNotEmpty()) {
            Text(errorText, color = MaterialTheme.colorScheme.error)
        }

        val rootFolders = mutableListOf<String>()
        val inboxSubfolders = mutableListOf<String>()

        folders.forEach { folder ->
            val upper = folder.uppercase()
            if (upper.startsWith("INBOX/") || upper.startsWith("INBOX.")) {
                inboxSubfolders.add(folder)
            } else {
                rootFolders.add(folder)
            }
        }

        inboxSubfolders.sortWith(Comparator { a, b ->
            ImapConnector.displayNameFor(a).compareTo(ImapConnector.displayNameFor(b), ignoreCase = true)
        })

        rootFolders.sortWith(Comparator { a, b ->
            val aIsTrash = ImapConnector.isTrashFolder(a) || ImapConnector.isTrashFolder(ImapConnector.displayNameFor(a))
            val bIsTrash = ImapConnector.isTrashFolder(b) || ImapConnector.isTrashFolder(ImapConnector.displayNameFor(b))
            val aIsSpam = ImapConnector.isSpamFolder(a) || ImapConnector.isSpamFolder(ImapConnector.displayNameFor(a))
            val bIsSpam = ImapConnector.isSpamFolder(b) || ImapConnector.isSpamFolder(ImapConnector.displayNameFor(b))

            val aRank = when {
                aIsTrash -> 3
                aIsSpam -> 2
                else -> 1
            }
            val bRank = when {
                bIsTrash -> 3
                bIsSpam -> 2
                else -> 1
            }

            if (aRank != bRank) {
                aRank.compareTo(bRank)
            } else {
                ImapConnector.displayNameFor(a).compareTo(ImapConnector.displayNameFor(b), ignoreCase = true)
            }
        })

        LazyColumn(
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            rootFolders.forEach { folder ->
                item(key = folder) {
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth().clickable { onSelectFolder(folder) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                ImapConnector.displayNameFor(folder),
                                fontWeight = FontWeight.SemiBold
                            )
                            val count = folderCounts[folder]
                            if (count != null) {
                                Text(
                                    text = "${count.first} / ${count.second}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (count.first > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (folder.equals("INBOX", ignoreCase = true)) {
                    items(inboxSubfolders, key = { it }) { sub ->
                        ElevatedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 24.dp)
                                .clickable { onSelectFolder(sub) },
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    ImapConnector.displayNameFor(sub),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                val count = folderCounts[sub]
                                if (count != null) {
                                    Text(
                                        text = "${count.first} / ${count.second}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (count.first > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
