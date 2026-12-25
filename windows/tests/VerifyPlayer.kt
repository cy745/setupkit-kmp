@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import dev.nativedesktop.WindowsRuntime
import kotlinx.cinterop.*
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.windows.*
import kotlin.coroutines.*

// Only linked into the isolated test player. The actual SDK runs unchanged.
fun main(args: Array<String>) {
    val fs = FileSystem.SYSTEM
    val home = memScoped {
        val path = allocArray<kotlinx.cinterop.UShortVar>(32768)
        check(GetModuleFileNameW(null, path, 32768u) in 1u..32767u)
        path.toKString().toPath().parent!!
    }
    val data = home.parent!!.parent!! / "data"
    check(data.parent!!.parent!!.name.startsWith("NDVerify"))
    val build = home.name.toInt()
    val client = WindowsRuntime(build, args)
    val pid = GetCurrentProcessId().toString()
    if (client.validating) {
        fs.write(data / "ready.txt") { writeUtf8(pid) }
        client.confirmCandidate()
    }
    client.markReady()
    val offer = data / "offer"
    if (fs.exists(offer)) {
        val (target, sha) = fs.read(offer) { readUtf8().split(" ") }
        fs.delete(offer)
        val bytes = fs.read(data / "fixture.zip") { readByteArray() }
        val run: suspend () -> Unit = {
            client.prepare(target.toInt(), bytes.size.toLong(), sha, {}) { write -> write(bytes, bytes.size) }
        }
        var done = false
        run.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) { result.getOrThrow(); done = true }
        })
        check(done)
        client.install()
    } else {
        fs.write(data / "started.txt") { writeUtf8(pid) }
    }
    client.finish(build == 102)
}
