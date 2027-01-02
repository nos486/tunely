import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipInputStream

// Tunely for Windows and Linux, each on x64: the Mac app's window and what is behind it, with what these two
// need instead of macOS's own (src/main). Each is built on its own system.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

val onWindows = System.getProperty("os.name").startsWith("Windows")

// As in mac/app.
val release = System.getenv("TUNELY_VERSION").orEmpty()
val testBuild = System.getenv("TUNELY_BUILD") ?: "0"
val appVersion = release.ifEmpty { "test-$testBuild" }

// Xray-core's own program, the version that the other apps have (mac/app, app/build.gradle.kts). Bump the
// version and the hashes together; Xray publishes them next to each file (.dgst). Windows' has Wintun with
// it, the driver of the tunnel.
val xrayVersion = "v26.11.9"
val xrayZip = if (onWindows) "Xray-windows-64.zip" else "Xray-linux-64.zip"
val xraySha256 = if (onWindows) "1262522266337b824f07beb8e1375786b437683b3890105469088f8e17e0a69d" else "b651f7e1d9966ee2c1b1ee1bf8b52c72771824d3065dce96bbc8bcc19ed95f82"
val resourcesDir = layout.buildDirectory.dir("system")
val parts = resourcesDir.map { it.dir(if (onWindows) "windows-x64" else "linux-x64") }

val xray by tasks.registering {
    val out = parts
    val url = "https://github.com/XTLS/Xray-core/releases/download/$xrayVersion/$xrayZip"
    val sha = xraySha256
    val files = if (onWindows) mapOf("xray.exe" to "xray.exe", "LICENSE" to "xray-LICENSE", "wintun.dll" to "wintun.dll", "LICENSE-Wintun" to "wintun-LICENSE")
    else mapOf("xray" to "xray", "LICENSE" to "xray-LICENSE")
    inputs.property("sha256", sha)
    outputs.files(files.values.map { name -> out.map { it.file(name) } })
    doLast {
        val zip = URI(url).toURL().openStream().use { it.readBytes() }
        val got = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }
        if (got != sha) throw GradleException("$url checksum mismatch: expected $sha, got $got")
        ZipInputStream(zip.inputStream()).use { z ->
            generateSequence { z.nextEntry }.forEach { e ->
                val f = out.get().file(files[e.name] ?: return@forEach).asFile
                f.outputStream().use { z.copyTo(it) }
                if (e.name == "xray") f.setExecutable(true)
            }
        }
    }
}

// What is in C: the VPN protocols that carry packets (jni/netstack), and what counts the use of each
// app (desktop/native). They need gcc, on Windows MinGW-w64's, and Git for its bash.
val bash = if (onWindows) (System.getenv("TUNELY_BASH") ?: "C:\\Program Files\\Git\\bin\\bash.exe") else "/bin/bash"

fun native(name: String, sources: File, file: String) = tasks.register(name) {
    val lwip = file("../../app/src/main/jni/hev-socks5-tunnel/third-part/lwip/src/core/tcp.c")
    val out = parts.map { it.file(file) }
    val java = System.getProperty("java.home")
    val shell = bash
    inputs.dir(sources)
    inputs.files(lwip)
    outputs.files(out)
    doLast {
        if (!lwip.exists()) throw GradleException("app/src/main/jni/hev-socks5-tunnel is empty. Get it with: git submodule update --init --recursive")
        val p = ProcessBuilder(shell, File(sources, "build.sh").invariantSeparatorsPath, out.get().asFile.invariantSeparatorsPath)
            .redirectErrorStream(true).apply { environment()["JAVA_HOME"] = java.replace('\\', '/') }.start()
        val said = p.inputStream.readBytes().decodeToString()
        if (p.waitFor() != 0) throw GradleException("$name was not built.\n$said")
    }
}

val netstackFile = if (onWindows) "tunely-netstack.dll" else "libtunely-netstack.so"
val netstack = native("netstack", file("../../app/src/main/jni/netstack"), netstackFile)
val meter = native("meter", file("../native"), if (onWindows) "tunely-meter.exe" else "tunely-meter")

sourceSets.main {
    // All but src/macos of the Mac app.
    kotlin.srcDir("../../mac/app/src/main/kotlin")
    // As the Mac app has them: the lists, what reads Keyhan's licence files, and the icons.
    resources.srcDir("../../app/src/main/assets")
    kotlin.srcDir("../../app/keyhan/java")
    kotlin.srcDir("../../app/shared/java")
}

sourceSets.test { kotlin.srcDir("../../mac/app/src/sharedTest/kotlin") }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.zxing)
    implementation(libs.jna.platform)

    testImplementation(libs.junit)
}

tasks.test {
    dependsOn(xray, netstack, meter)
    // The saved data is one for a whole program, so each test class gets its own.
    forkEvery = 1
    val dir = parts.get().asFile
    systemProperty("tunely.parts", dir.path)
    systemProperty("tunely.xray", File(dir, if (onWindows) "xray.exe" else "xray").path)
    systemProperty("tunely.netstack", File(dir, netstackFile).path)
    systemProperty("tunely.screens", layout.buildDirectory.dir("screens").get().asFile.path)
    systemProperty("java.awt.headless", "true")
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        // The test of the VPN tells what it saw when it fails.
        showStandardStreams = System.getenv("TUNELY_VPN_TEST") != null
    }
}

compose.desktop.application {
    mainClass = "app.tunely.desktop.MainKt"
    jvmArgs("-Dtunely.version=$appVersion")
    nativeDistributions {
        targetFormats(TargetFormat.Msi)
        packageName = if (onWindows) "Tunely" else "tunely"
        // Installers take numbers only. A release can be installed over any test build.
        packageVersion = release.ifEmpty { "0.0.$testBuild" }
        description = "Tunely"
        vendor = "Tunely"
        appResourcesRootDir.set(resourcesDir)
        // What the code reaches by name, which the packager can't see: elliptic curves for TLS, and names.
        modules("jdk.crypto.ec", "java.naming", "jdk.unsupported")
        windows {
            iconFile.set(file("icon.ico"))
            // For all users: the part that runs as an administrator is where only administrators can write.
            perUserInstall = false
            menu = true
            shortcut = true
            // By this an installer knows the older version, so it never changes.
            upgradeUuid = "8fed498f-75fa-4456-8546-83bac9efdfa8"
        }
        linux {
            iconFile.set(file("icon.png"))
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(xray, netstack, meter) }

// The packager drops the permission to run from the files it copies.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val app = layout.buildDirectory.dir("compose/binaries/main/app")
    val names = listOf("xray", "tunely-meter")
    doLast {
        val programs = app.get().asFile.walk().filter { it.isFile && it.nameWithoutExtension in names }.toList()
        if (programs.size != names.size) throw GradleException("Not all programs are in the app: $programs")
        programs.forEach { it.setExecutable(true, false) }
    }
}

// What people download, with the names that a release has.
val dist = layout.buildDirectory.dir("dist")
val distName = "tunely-" + if (release.isEmpty()) appVersion else "v$release"
val msi by tasks.registering(Copy::class) {
    dependsOn("packageMsi")
    from(layout.buildDirectory.dir("compose/binaries/main/msi")) { include("*.msi") }
    into(dist)
    rename { "$distName-windows-x64.msi" }
}

// Not the packager's own .deb: its scripts fail where there is no desktop's menu, and then so does all of it.
// This one has only files, in the places where every desktop looks.
val deb by tasks.registering {
    dependsOn("createDistributable")
    val app = layout.buildDirectory.dir("compose/binaries/main/app/tunely")
    val out = dist.map { it.file("$distName-linux-x64.deb") }
    val icon = file("icon.png")
    val root = temporaryDir
    val number = release.ifEmpty { "0.0.$testBuild" }
    inputs.dir(app)
    inputs.file(icon)
    inputs.property("number", number)
    outputs.file(out)
    doLast {
        fun tell(vararg command: String) {
            val p = ProcessBuilder(*command).redirectErrorStream(true).start()
            val said = p.inputStream.readBytes().decodeToString()
            if (p.waitFor() != 0) throw GradleException("${command[0]}: $said")
        }
        root.deleteRecursively()
        fun file(path: String) = File(root, path).apply { parentFile.mkdirs() }
        tell("cp", "-a", app.get().asFile.path, file("opt/tunely").path)
        icon.copyTo(file("usr/share/icons/hicolor/512x512/apps/tunely.png"))
        file("usr/share/applications/tunely.desktop").writeText(
            "[Desktop Entry]\nType=Application\nName=Tunely\nComment=VPN connections, a firewall and the use of each app\n" +
                "Exec=/opt/tunely/bin/tunely\nIcon=tunely\nCategories=Network;\nStartupWMClass=app-tunely-desktop-MainKt\n",
        )
        Files.createSymbolicLink(file("usr/bin/tunely").toPath(), Path.of("/opt/tunely/bin/tunely"))
        file("DEBIAN/control").writeText(
            "Package: tunely\nVersion: $number\nArchitecture: amd64\nSection: net\nPriority: optional\n" +
                "Maintainer: Tunely <tunely@users.noreply.github.com>\nInstalled-Size: ${root.walk().filter { it.isFile }.sumOf { it.length() } / 1024}\n" +
                "Depends: libc6 (>= 2.35), libasound2 | libasound2t64, libfontconfig1, libfreetype6, libgl1, libx11-6, libxext6, libxi6, libxrender1, libxtst6, iproute2\n" +
                // For the VPN's question, the keyring and messages.
                "Recommends: pkexec | policykit-1, libsecret-tools, libnotify-bin\n" +
                "Description: V2Ray, SSH, OpenVPN, WireGuard and other VPN connections\n",
        )
        out.get().asFile.parentFile.mkdirs()
        tell("chmod", "-R", "u=rwX,go=rX", root.path)
        tell("dpkg-deb", "--root-owner-group", "--build", root.path, out.get().asFile.path)
    }
}

/** For Linux without .deb: a folder that is only to unpack. */
val archive by tasks.registering(Exec::class) {
    dependsOn("createDistributable")
    val out = dist.map { it.file("$distName-linux-x64.tar.gz").asFile }
    val from = layout.buildDirectory.dir("compose/binaries/main/app")
    outputs.file(out)
    doFirst { out.get().parentFile.mkdirs() }
    commandLine("tar", "-czf", out.get().path, "--owner=0", "--group=0", "-C", from.get().asFile.path, "tunely")
}

tasks.register("packages") {
    if (onWindows) dependsOn(msi) else dependsOn(deb, archive)
}
