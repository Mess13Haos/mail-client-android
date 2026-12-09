package com.example.mailclient

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.Dp

private val avatarPalette = listOf(
    Color(0xFFE57373), Color(0xFF64B5F6), Color(0xFF81C784),
    Color(0xFFFFB74D), Color(0xFFBA68C8), Color(0xFF4DB6AC),
    Color(0xFFF06292), Color(0xFF9575CD)
)

private fun avatarColorFor(text: String): Color {
    val index = (text.hashCode().let { if (it < 0) -it else it }) % avatarPalette.size
    return avatarPalette[index]
}

private fun avatarLetterFor(text: String): String {
    val nameOnly = text.substringBefore("<").trim()
    val source = nameOnly.ifBlank { text }
    return source.firstOrNull()?.uppercase() ?: "?"
}

private fun md5(input: String): String {
    return try {
        val bytes = MessageDigest.getInstance("MD5").digest(input.trim().lowercase().toByteArray())
        bytes.joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        ""
    }
}

@Composable
fun UserAvatar(identifier: String, size: Dp = 40.dp) {
    val email = if (identifier.contains("@")) ImapConnector.extractEmailAddress(identifier) else identifier
    var bitmap by remember(email) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(email) {
        if (email.contains("@")) {
            withContext(Dispatchers.IO) {
                try {
                    val hash = md5(email)
                    val urlStr = "https://www.gravatar.com/avatar/$hash?s=200&d=404"
                    val url = URL(urlStr)
                    val connection = url.openConnection() as HttpURLConnection
                    connection.connectTimeout = 2500
                    connection.readTimeout = 2500
                    if (connection.responseCode == 200) {
                        val bmp = connection.inputStream.use { BitmapFactory.decodeStream(it) }
                        if (bmp != null) {
                            bitmap = bmp.asImageBitmap()
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = email,
            modifier = Modifier
                .size(size)
                .clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(avatarColorFor(email)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                avatarLetterFor(email),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
