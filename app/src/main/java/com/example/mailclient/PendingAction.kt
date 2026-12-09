package com.example.mailclient

/**
 * Действие с письмом, ожидающее подтверждения (кнопки «Удалить», «Спам»,
 * «Переместить», «Восстановить»). Нужно и списку писем, и экрану письма.
 */
internal enum class PendingAction { NONE, DELETE, SPAM, MOVE, RESTORE }
