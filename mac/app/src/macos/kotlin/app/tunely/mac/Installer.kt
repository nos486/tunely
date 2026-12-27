package app.tunely.mac

import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Puts a new Tunely.app, from a disk image, in the place of the one that runs. */
object Installer {
    /** What the release has about the newest one. */
    const val NEWEST = "mac.json"
    fun fileName(version: String) = "tunely-v$version-mac.dmg"

    /** The Tunely.app that [program] is in, or null when it is not in one. */
    fun appOf(program: File): File? = program.parentFile?.parentFile?.parentFile?.takeIf { it.name.endsWith(".app") }

    /** Throws if [app] can't be replaced. */
    fun check(app: File) {
        if (!Files.isWritable(app.parentFile.toPath())) throw IOException("Tunely can't replace itself in ${app.parent}. Move it to Applications, open it from there and try again")
    }

    /**
     * Puts the app in [image] next to [app] while Tunely runs. update.sh swaps the two once the program
     * [pid] has ended, and opens the new one. What goes wrong then is in [failure] the next time.
     */
    fun installAfterEnd(app: File, image: File, pid: Long, failure: File, command: (List<String>) -> Finished) {
        val new = File(app.parentFile, ".Tunely-update.app")
        unpack(image, new, command)
        image.delete()
        val script = Installer::class.java.getResource("/update.sh")?.readText() ?: throw IOException("update.sh is missing from this build")
        val nothing = File("/dev/null")
        ProcessBuilder("/bin/bash", "-c", script, "tunely-update", "$pid", app.path, new.path, failure.path)
            .redirectInput(nothing).redirectOutput(nothing).redirectError(nothing).start()
    }

    /** Copies the app in the disk image [image] to [to]. */
    private fun unpack(image: File, to: File, command: (List<String>) -> Finished) {
        fun must(what: String, vararg args: String) {
            val r = command(args.toList())
            if (r.code != 0) throw IOException("$what: ${r.output.take(300)}")
        }
        val mount = Files.createTempDirectory("tunely-update").toFile()
        to.deleteRecursively()
        try {
            must("The download could not be opened", "/usr/bin/hdiutil", "attach", "-nobrowse", "-readonly", "-noautoopen", "-mountpoint", mount.path, image.path)
            try {
                must("The new version could not be copied", "/usr/bin/ditto", File(mount, "Tunely.app").path, to.path)
            } finally {
                command(listOf("/usr/bin/hdiutil", "detach", "-force", mount.path))
            }
            must("The new version is damaged", "/usr/bin/codesign", "--verify", "--deep", "--strict", to.path)
        } catch (e: Exception) {
            to.deleteRecursively()
            throw e
        } finally {
            // Only the empty folder: if the image is still there, its files are not ours to delete.
            mount.delete()
        }
    }
}
