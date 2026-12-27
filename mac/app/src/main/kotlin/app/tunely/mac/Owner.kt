package app.tunely.mac

/**
 * The one of [apps] that [program] belongs to, by its path, or null for none. Of an app inside another, the inner one.
 * Like the tunnel, which tells apps apart by the same words ([MacApps.programs]).
 */
fun ownerOf(program: String, apps: Collection<String>): String? {
    val name = program.substringAfterLast('/')
    // Names of files that only differ in capitals are the same on macOS and Windows.
    fun isIt(word: String) = if (word.endsWith("/")) program.startsWith(word, ignoreCase = true)
    else listOf(program, name, name.removeSuffix(".exe")).any { it.equals(word, ignoreCase = true) }
    return apps.filter(Os::isApp).mapNotNull { app ->
        (if (app == AppMeter.SYSTEM) Programs.SYSTEM_FOLDERS else MacApps.programs(app)).filter(::isIt).maxOfOrNull { it.length }?.let { app to it }
    }.maxByOrNull { it.second }?.first
}
