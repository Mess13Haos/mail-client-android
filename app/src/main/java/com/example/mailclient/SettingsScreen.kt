package com.example.mailclient

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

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
