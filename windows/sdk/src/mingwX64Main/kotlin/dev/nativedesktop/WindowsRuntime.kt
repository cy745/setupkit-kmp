@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.nativedesktop

import dev.nativedesktop.win32.*
import kotlinx.cinterop.*
import okio.*
import okio.Path.Companion.toPath
import platform.windows.*

/** One instance per managed process. The host owns UI dispatch, HTTP and shutdown. */
class WindowsRuntime(private val build: Int, args: Array<String>) {
    private val id = args.first()
    private val base = args[1].toInt()
    private val token = args.getOrNull(2)
    val validating get() = token != null
    private val fs = FileSystem.SYSTEM
    private val data = memScoped {
        val buf = allocArray<kotlinx.cinterop.UShortVar>(32768)
        check(GetModuleFileNameW(null, buf, 32768u) in 1u..32767u)
        val dir = checkNotNull(buf.toKString().toPath().parent)
        check(dir.name == build.toString() && dir.parent?.name == "versions")
        checkNotNull(dir.parent?.parent) / "data"
    }
    private val selector = data / "state.json"
    private val archive = data / "update.zip"
    private var prepared: Pair<Int,String>? = null
    init {
        val key = Regex("[0-9a-f]{32}")
        require(args.size in 2..3 && base in 1..build && key.matches(id) && (token == null || key.matches(token)))
        check(memScoped { nd_begin("Local\\NativeDesktop.$id".wcstr.ptr) } != 0)
    }

    fun databasePath(original: String) = if (base == build) original else "$original.nd-$id-$build"
    fun selectedAtMillis(): Long? = try {
        fs.read(selector) { selectionTimeMillis(readUtf8(), build) }
    } catch (_: IOException) {
        null // Display metadata must not prevent startup.
    }
    fun isBlocked(target: Int) = fs.read(selector) { readUtf8().contains("\"blocked\":$target,") }

    /** Call off the UI thread once the candidate has opened its data and presented its window. */
    fun confirmCandidate() {
        checkNotNull(token)
        val grant = checkNotNull(OpenEventW(0x00100000u, 0, "Local\\$token.go"))
        try {
            val probe = checkNotNull(OpenEventW(2u, 0, "Local\\$token.ready"))
            try { check(SetEvent(probe) != 0 && WaitForSingleObject(grant, 30000u) == 0u) }
            finally { CloseHandle(probe) }
        } finally { CloseHandle(grant) }
    }

    fun markReady() {
        check(memScoped { nd_live((data / "runtime.json").toString().wcstr.ptr) } != 0)
    }
    fun finish(crashed: Boolean) = nd_phase(if (crashed) 3 else 0)

    /** Stream once, verify before exposing the archive. Caller serializes preparation and install. */
    suspend fun prepare(target: Int, size: Long, sha256: String, progress: (Int) -> Unit,
                        download: suspend ((ByteArray, Int) -> Unit) -> Unit) {
        require(target > build && !isBlocked(target))
        prepared = null
        val temp = data / "update.part"
        if (fs.exists(temp)) fs.delete(temp)
        try {
            verifyDownload(fs.sink(temp, mustCreate = true), size, sha256, progress, download)
            fs.atomicMove(temp, archive)
            prepared = target to sha256
        } finally { fs.delete(temp, mustExist = false) }
    }

    /** The caller must now close its window normally to release the session. */
    fun install() {
        val (target, hash) = checkNotNull(prepared)
        val helper = checkNotNull(data.parent) / "Maintenance.exe"
        check(memScoped { nd_install(helper.toString().wcstr.ptr, target, hash.wcstr.ptr) } != 0)
        prepared = null
    }
}

// Store.Promote sets this deadline once. Blocking a failed candidate rewrites
// state.json without moving the deadline. Fresh installs and rollbacks clear it.
private const val ROLLBACK_SECONDS = 7L * 86400
internal fun selectionTimeMillis(state: String, build: Int): Long? {
    if (!state.startsWith("""{"current":$build,"previous":""")) return null
    val previous = state.substringAfter("\"previous\":").substringBefore(',').toIntOrNull() ?: return null
    val until = state.substringAfter("\"until\":").substringBefore(',').toLongOrNull() ?: return null
    if (previous !in 1 until build || until !in (ROLLBACK_SECONDS + 1)..253402300799L) return null
    return (until - ROLLBACK_SECONDS) * 1000
}

internal suspend fun verifyDownload(sink: Sink, size: Long, sha256: String, progress: (Int) -> Unit,
                                    download: suspend ((ByteArray, Int) -> Unit) -> Unit) {
    val digest = HashingSink.sha256(sink)
    digest.buffer().use { out ->
        require(size in 1L..536870912L && Regex("[0-9a-f]{64}").matches(sha256))
        var total = 0L
        var last = -1
        download { bytes, n ->
            require(n in 0..bytes.size && total + n <= size)
            out.write(bytes, 0, n)
            total += n
            val percent = (total * 100 / size).toInt()
            if (percent != last) { last = percent; progress(percent) }
        }
        check(total == size)
    }
    check(digest.hash.hex() == sha256)
}
