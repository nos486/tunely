package app.tunely.mac

import app.tunely.data.Used
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardSpeedTest {
    @Test fun readsNetstat() {
        assertNull(CardSpeed.bytesOf("            input          (en0)           output"))
        assertNull(CardSpeed.bytesOf("   packets  errs      bytes    packets  errs      bytes colls"))
        assertEquals(Used(up = 1_300, down = 48_000), CardSpeed.bytesOf("        40     0      48000         12     0       1300     0"))
    }
}
