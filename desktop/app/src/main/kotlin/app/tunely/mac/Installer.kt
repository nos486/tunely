package app.tunely.mac

import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Puts a new Tunely in the place of the one that runs: on Windows with its installer, on Linux as a package
 * if it came as one, or else by swapping the folder it was unpacked to.
 */
object Installer {
    private val folder: File? by lazy { Updates.runningApp() }

    /** Debian's package manager knows this one. */
    private val isPackage: Boolean by lazy { folder?.let { f -> runCatching { run("dpkg-query", "-S", program(f).path).code == 0 }.getOrDefault(false) } ?: false }

    /** What the release has about the newest one. */
    val NEWEST: String get() = if (Os.windows) "windows.json" else if (isPackage) "linux-deb.json" else "linux.json"
    fun fileName(version: String) = "tunely-v$version-" + if (Os.windows) "windows-x64.msi" else if (isPackage) "linux-x64.deb" else "linux-x64.tar.gz"

    /** The folder of the Tunely that [program] belongs to. */
    fun appOf(program: File): File? = if (Os.windows) program.parentFile else program.parentFile?.parentFile

    fun program(app: File) = File(app, if (Os.windows) "Tunely.exe" else "bin/tunely")

    /** Throws if [app] can't be replaced. */
    fun check(app: File) {
        if (!Os.windows && !isPackage && !Files.isWritable(app.parentFile.toPath())) throw IOException("Tunely can't replace itself in ${app.parent}. Move its folder to one of your own, and try again")
    }

    /** Installs [image] once the program [pid] has ended, and opens it. What goes wrong then is in [failure] the next time. */
    fun installAfterEnd(app: File, image: File, pid: Long, failure: File, command: (List<String>) -> Finished) {
        val how = if (Os.windows) listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script("update.ps1"))
        else listOf("/bin/sh", "-c", script("update.sh"))
        val ready = if (Os.windows || isPackage) image else unpack(app, image, command)
        ProcessBuilder(how).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).apply {
            environment() += mapOf(
                "TUNELY_PID" to "$pid", "TUNELY_NEW" to ready.path, "TUNELY_APP" to app.path, "TUNELY_PROGRAM" to program(app).path,
                "TUNELY_FAILED" to failure.path, "TUNELY_KIND" to if (isPackage) "deb" else "folder",
            )
        }.start()
    }

    private fun script(name: String) = Installer::class.java.getResource("/$name")?.readText() ?: throw IOException("$name is missing from this build")

    /** Puts the folder in the archive [image] next to [app]. */
    private fun unpack(app: File, image: File, command: (List<String>) -> Finished): File {
        val new = File(app.parentFile, ".tunely-update").apply { deleteRecursively(); mkdirs() }
        val r = command(listOf("tar", "-xzf", image.path, "-C", new.path, "--strip-components", "1", "--no-same-owner"))
        if (r.code != 0 || !program(new).canExecute()) {
            new.deleteRecursively()
            throw IOException("The download could not be unpacked: ${r.output.take(300)}")
        }
        image.delete()
        return new
    }
}
