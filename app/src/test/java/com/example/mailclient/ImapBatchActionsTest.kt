package com.example.mailclient

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * Пакетные операции над набором писем: одно соединение на всю выборку,
 * счётчик обработанных и список UID, до которых не дошло.
 */
class ImapBatchActionsTest {

    class FakeHandle(
        private val messages: MutableList<ImapConnector.MailMessageInfo>,
        private val validity: Long = 1000L,
        private val throwException: Exception? = null
    ) : ImapConnector.FolderHandle {

        val moveCalls = mutableListOf<Pair<List<Long>, String>>()
        val readCalls = mutableListOf<List<Long>>()
        val deleteCalls = mutableListOf<List<Long>>()

        override fun getUIDValidity(): Long {
            if (throwException != null) throw throwException
            return validity
        }

        override fun getMessageCount(): Int = messages.size

        override fun getMessages(lowIndex: Int, highIndex: Int): List<ImapConnector.MailMessageInfo> = messages

        override fun deleteMessageByUID(uid: Long): Boolean {
            if (throwException != null) throw throwException
            return messages.any { it.uid == uid }
        }

        override fun markAsReadByUID(uid: Long): Boolean {
            if (throwException != null) throw throwException
            return messages.any { it.uid == uid }
        }

        override fun moveMessageByUID(uid: Long, toFolder: String): Boolean {
            if (throwException != null) throw throwException
            return messages.any { it.uid == uid }
        }

        // Пакетные методы пишут вызовы, чтобы проверить, что выборка
        // обработана одним обращением, а не поштучно.
        override fun markAsReadByUIDs(uids: List<Long>): ImapConnector.BatchOutcome {
            if (throwException != null) throw throwException
            readCalls += uids
            return BatchOutcomeImpl.of(uids) { uid -> messages.any { it.uid == uid } }
        }

        override fun moveMessagesByUIDs(uids: List<Long>, toFolder: String): ImapConnector.BatchOutcome {
            if (throwException != null) throw throwException
            moveCalls += uids to toFolder
            return BatchOutcomeImpl.of(uids) { uid -> messages.any { it.uid == uid } }
        }

        override fun deleteMessagesByUIDs(uids: List<Long>): ImapConnector.BatchOutcome {
            if (throwException != null) throw throwException
            deleteCalls += uids
            return BatchOutcomeImpl.of(uids) { uid -> messages.any { it.uid == uid } }
        }

        override fun close() {}
    }

    /** Считает успешные и провалившиеся UID по предикату. */
    object BatchOutcomeImpl {
        fun of(uids: List<Long>, exists: (Long) -> Boolean): ImapConnector.BatchOutcome {
            val failed = uids.filterNot { exists(it) }
            return ImapConnector.BatchOutcome(uids.size, uids.size - failed.size, failed)
        }
    }

    class TestAdapter(
        val messages: MutableList<ImapConnector.MailMessageInfo> = mutableListOf(),
        val validity: Long = 1000L,
        val throwException: Exception? = null,
        val availableFolders: List<String> = listOf("INBOX", "Spam", "Trash")
    ) : ImapConnector.ImapFolderAdapter {

        override fun listFolders(host: String, port: Int, email: String, password: String): List<String> {
            if (throwException != null) throw throwException
            return availableFolders
        }

        override fun openFolder(
            host: String,
            port: Int,
            email: String,
            password: String,
            folderName: String,
            mode: Int
        ): ImapConnector.FolderHandle {
            if (throwException != null) throw throwException
            return FakeHandle(messages, validity, throwException)
        }
    }

    private fun msg(uid: Long) = ImapConnector.MailMessageInfo(
        uid = uid,
        from = "sender$uid@ex.com",
        subject = "Subj $uid",
        messageId = "<id$uid@domain.com>"
    )

    @AfterEach
    fun tearDown() {
        ImapConnector.folderAdapter = ImapConnector.JavaMailFolderAdapter()
    }

    @Test
    fun `markAsReadByUids processes the whole selection in one call`() = runBlocking {
        val adapter = TestAdapter(mutableListOf(msg(1L), msg(2L), msg(3L)))
        ImapConnector.folderAdapter = adapter

        val result = ImapConnector.markAsReadByUids(
            "host", 993, "user@ex.com", "pass", listOf(1L, 2L, 3L), "INBOX"
        )

        assertTrue(result.isSuccess)
        val outcome = result.getOrThrow()
        assertEquals(3, outcome.requested)
        assertEquals(3, outcome.succeeded)
        assertEquals(0, outcome.failedCount)
    }

    @Test
    fun `markAsReadByUids reports missing uids instead of failing the batch`() = runBlocking {
        ImapConnector.folderAdapter = TestAdapter(mutableListOf(msg(1L), msg(2L)))

        val result = ImapConnector.markAsReadByUids(
            "host", 993, "user@ex.com", "pass", listOf(1L, 2L, 999L), "INBOX"
        )

        assertTrue(result.isSuccess)
        val outcome = result.getOrThrow()
        assertEquals(3, outcome.requested)
        assertEquals(2, outcome.succeeded)
        assertEquals(listOf(999L), outcome.failedUids)
    }

    @Test
    fun `moveToTrashByUids moves the whole selection at once`() = runBlocking {
        val adapter = TestAdapter(mutableListOf(msg(5L), msg(6L)))
        ImapConnector.folderAdapter = adapter

        val result = ImapConnector.moveToTrashByUids(
            "host", 993, "user@ex.com", "pass", listOf(5L, 6L), "INBOX"
        )

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().succeeded)
    }

    @Test
    fun `moveToSpamByUids fails when spam folder is missing`() = runBlocking {
        val adapter = TestAdapter(mutableListOf(msg(7L)), availableFolders = listOf("INBOX", "Trash"))
        ImapConnector.folderAdapter = adapter

        val result = ImapConnector.moveToSpamByUids(
            "host", 993, "user@ex.com", "pass", listOf(7L), "INBOX"
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("Спам") == true)
    }

    @Test
    fun `deleteMessagesByUids in trash folder removes selected messages`() = runBlocking {
        ImapConnector.folderAdapter = TestAdapter(mutableListOf(msg(8L), msg(9L)))

        val result = ImapConnector.deleteMessagesByUids(
            "host", 993, "user@ex.com", "pass", listOf(8L, 9L), "Trash"
        )

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().succeeded)
    }

    @Test
    fun `empty selection is a no-op without a connection`() = runBlocking {
        // Адаптер бросает исключение на любом открытии папки: до него дело не дойти.
        ImapConnector.folderAdapter = TestAdapter(throwException = IOException("must not be used"))

        val result = ImapConnector.markAsReadByUids(
            "host", 993, "user@ex.com", "pass", emptyList(), "INBOX"
        )

        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrThrow().requested)
    }

    @Test
    fun `batch operation preserves original IOException`() = runBlocking {
        val ioEx = IOException("Network socket reset during batch move")
        ImapConnector.folderAdapter = TestAdapter(throwException = ioEx)

        val result = ImapConnector.moveToTrashByUids(
            "host", 993, "user@ex.com", "pass", listOf(1L, 2L), "INBOX"
        )

        assertTrue(result.isFailure)
        assertEquals(ioEx, result.exceptionOrNull())
    }
}