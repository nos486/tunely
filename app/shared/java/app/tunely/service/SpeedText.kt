package app.tunely.service

import java.util.Locale

/** A speed as a number of three places at most, and its unit. */
fun speedParts(bytes: Long): Pair<String, String> {
    val kb = bytes.coerceAtLeast(0) / 1024.0
    if (kb < 999.5) return Math.round(kb).toString() to "KB/s"
    val mb = kb / 1024
    return (if (mb < 9.95) String.format(Locale.US, "%.1f", mb) else Math.round(mb).toString()) to "MB/s"
}

fun speedText(bytes: Long): String = speedParts(bytes).let { (n, unit) -> "$n $unit" }
