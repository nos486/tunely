package app.tunely.mac

import app.tunely.Host
import app.tunely.data.Store
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest

/** The folder that Linux without .deb has. What looks for versions and downloads is tested with the Mac app. */
class UpdatesTest {
    private val dir: File = Files.createTempDirectory("tunely").toFile()
    private val app = File(dir, "apps/tunely")
    private val files = File(dir, "files").apply { mkdirs() }
    private val opened = File(dir, "opened")
    private val served = HashMap<String, ByteArray>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val body = served[x.requestURI.path]
            x.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
            body?.let { x.responseBody.write(it) }
            x.close()
        }
        start()
    }

    /** Stands for Tunely, which has to end before it is replaced. */
    private val running: Process by lazy { ProcessBuilder("sleep", "60").start() }

    @After fun end() {
        server.stop(0)
        running.destroyForcibly()
    }

    private fun make(at: File, says: String) = File(at, "bin/tunely").apply {
        parentFile.mkdirs()
        writeText("#!/bin/sh\necho $says > '$opened'\n")
        setExecutable(true)
    }

    private fun install(content: String): Updates {
        Host.current = MacHost(files, File(dir, "xray"), { ByteArray(32) }, fakeProxy(dir))
        Store.init()
        make(app, "old")
        val new = File(dir, "new/$content").also { make(it, "new") }
        val image = File(dir, "new.tar.gz")
        assertEquals(0, run("tar", "-czf", image.path, "-C", new.parent, new.name).code)
        val bytes = image.readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        served["/debug/linux.json"] = """{"version":"0.12.0","sha256":"$sha","size":${bytes.size}}""".toByteArray()
        served["/v0.12.0/tunely-v0.12.0-linux-x64.tar.gz"] = bytes
        val u = Updates(files, "0.11.0", app, "http://127.0.0.1:${server.address.port}", running.pid()) { running.destroy() }
        u.look(quiet = false)
        u.installNow((u.state.value as UpdateState.Available).release)
        return u
    }

    @Test fun replacesTheFolderAfterItEnded() {
        assumeFalse(Os.windows)
        val u = install("tunely")
        assertFalse("${u.state.value}", u.state.value is UpdateState.Failed)
        for (i in 0..100) if (!opened.exists() || opened.length() == 0L) Thread.sleep(100)
        assertEquals("new", opened.readText().trim())
        assertEquals(listOf("tunely"), app.parentFile.list()!!.toList())
        assertFalse(File(files, "update/failed").exists())
    }

    @Test fun theScriptsAreInTheBuild() {
        for (name in listOf("update.ps1", "update.sh")) assertTrue(UpdatesTest::class.java.getResource("/$name") != null)
        assertTrue(if (Os.windows) Installer.fileName("1.2.3") == "tunely-v1.2.3-windows-x64.msi" else Installer.fileName("1.2.3") == "tunely-v1.2.3-linux-x64.tar.gz")
    }
}
