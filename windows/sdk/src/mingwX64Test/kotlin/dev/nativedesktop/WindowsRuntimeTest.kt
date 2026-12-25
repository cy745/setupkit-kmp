package dev.nativedesktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WindowsRuntimeTest {
    @Test
    fun failedCandidateDoesNotChangeLastSuccessfulUpdate() {
        val selected = """{"current":103,"previous":101,"until":1700604800,"blocked":0,"id":"${"a".repeat(32)}"}"""
        assertEquals(1700000000000L, selectionTimeMillis(selected, 103))
        assertEquals(1700000000000L, selectionTimeMillis(selected.replace("blocked\":0", "blocked\":104"), 103))
        assertEquals(null, selectionTimeMillis(selected, 104))
    }

    @Test
    fun noUpdateTimeOnFreshInstallRollbackOrInvalidState() {
        for (blocked in listOf(0, 102)) {
            val state = """{"current":101,"previous":0,"until":0,"blocked":$blocked,"id":"${"a".repeat(32)}"}"""
            assertEquals(null, selectionTimeMillis(state, 101))
        }
        assertEquals(null, selectionTimeMillis("{}", 101))
    }

    private val payload = ByteArray(1000) { (it % 251).toByte() }

    private fun sha256(bytes: ByteArray): String =
        bytes.toByteString().sha256().hex()

    @Test
    fun streamsInChunksAndReportsProgressOnChange() = runTest {
        val progress = mutableListOf<Int>()
        val sink = Buffer()
        verifyDownload(sink, payload.size.toLong(), sha256(payload), { progress += it }) { emit ->
            for (i in 0 until 1000 step 250) emit(payload.copyOfRange(i, i+250),250)
        }
        assertEquals(payload.toList(), sink.readByteArray().toList())
        assertEquals(listOf(25, 50, 75, 100), progress)
    }

    @Test
    fun rejectsWrongHash() = runTest {
        val wrong = sha256(payload).map { if (it == 'a') 'b' else 'a' }.joinToString("")
        val sink = Buffer()
        assertFailsWith<IllegalStateException> {
            verifyDownload(sink, payload.size.toLong(), wrong, {}, { emit -> emit(payload, payload.size) })
        }
    }

    @Test
    fun rejectsTruncatedStream() = runTest {
        val sink = Buffer()
        assertFailsWith<IllegalStateException> {
            verifyDownload(sink, payload.size.toLong(), sha256(payload), {}, { emit -> emit(payload, 500) })
        }
    }

    @Test
    fun rejectsOversizedChunk() = runTest {
        val sink = Buffer()
        assertFailsWith<IllegalArgumentException> {
            verifyDownload(sink, payload.size.toLong(), sha256(payload), {}, { emit ->
                emit(payload, 600)
                emit(payload, 600)
            })
        }
    }

    @Test
    fun propagatesCancellationToDownload() = runTest {
        val started = CompletableDeferred<Unit>()
        val sink = Buffer()
        assertFailsWith<CancellationException> {
            verifyDownload(sink, payload.size.toLong(), sha256(payload), {}, {
                started.complete(Unit)
                throw CancellationException("download cancelled")
            })
        }
        assertTrue(started.isCompleted)
    }
}
