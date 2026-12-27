package app.tunely.mac

import app.tunely.data.Used
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

class SpeedBarTest {
    /** With what the system counts itself. */
    @Test fun seesADownload() = runBlocking {
        // The Mac app's tests run on Linux too, which has none of what this asks.
        assumeTrue("not this system's own app", runCatching { MacNetwork.read() }.getOrNull() != null)
        val seen = CopyOnWriteArrayList<Used>()
        val job = launch(Dispatchers.IO) { SpeedBar.speeds { seen += it } }
        val load = launch(Dispatchers.IO) {
            delay(3_000)
            val file = File.createTempFile("tunely", null)
            run("curl", "-sS", "-m", "30", "-o", file.path, "https://speed.cloudflare.com/__down?bytes=20000000", timeoutSec = 40)
            file.delete()
        }
        withTimeout(60_000) { while (seen.none { it.down > 1_000_000 }) delay(200) }
        load.join()
        withTimeout(10_000) { job.cancelAndJoin() }
    }
}
