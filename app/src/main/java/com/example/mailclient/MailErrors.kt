package com.example.mailclient

/**
 * Приводит ошибку к тексту, который можно показать пользователю.
 *
 * Исключения JavaMail и корутин нередко приходят без сообщения (например,
 * NullPointerException на API 25 его просто не имеет), из-за чего в интерфейсе
 * появлялось «Ошибка удаления: null» вместо внятной причины.
 */
internal fun Throwable.describeForUser(): String {
    val message = this.message?.trim().orEmpty()
    if (message.isNotEmpty()) return message
    return this::class.java.simpleName.ifBlank { "неизвестная ошибка" }
}

/**
 * True, если письма уже нет в папке: повторное действие над ним бессмысленно,
 * а пользователю вместо ошибки нужно вернуть список писем.
 */
internal fun Throwable.isMessageMissing(): Boolean {
    val text = (message ?: "").lowercase()
    return text.contains("не найден") || text.contains("не найдено") || text.contains("not found")
}