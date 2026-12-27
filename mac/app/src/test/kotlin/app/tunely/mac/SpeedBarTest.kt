package app.tunely.mac

import app.tunely.data.Used
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class SpeedBarTest {
    @Test fun readsNetstat() {
        assertNull(SpeedBar.bytesOf("            input          (en0)           output"))
        assertNull(SpeedBar.bytesOf("   packets  errs      bytes    packets  errs      bytes colls"))
        assertEquals(Used(up = 1_300, down = 48_000), SpeedBar.bytesOf("        40     0      48000         12     0       1300     0"))
    }

    /** With macOS's own netstat. */
    @Test fun seesADownload() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Mac"))
        val seen = CopyOnWriteArrayList<Used>()
        val job = launch(Dispatchers.IO) { SpeedBar.speeds { seen += it } }
        val load = launch(Dispatchers.IO) {
            delay(3_000)
            run("/usr/bin/curl", "-sS", "-m", "30", "-o", "/dev/null", "https://speed.cloudflare.com/__down?bytes=20000000", timeoutSec = 40)
        }
        withTimeout(60_000) { while (seen.none { it.down > 1_000_000 }) delay(200) }
        load.join()
        withTimeout(10_000) { job.cancelAndJoin() }
    }
}
