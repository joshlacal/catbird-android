package blue.catbird.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class DeviceActivityTimeTest {
    private val zone = ZoneId.of("America/New_York")

    @Test
    fun `UTC and offset timestamps represent the same local date and second`() {
        val text = checkNotNull(formatDeviceActivityTime("2027-01-01T00:04:05.441Z", Locale.US, zone))
        assertEquals(text, formatDeviceActivityTime("2027-01-01T01:04:05.441+01:00", Locale.US, zone))
        assertTrue(text.contains("Dec 31, 2026"))
        assertTrue(text.contains("7:04:05"))
    }

    @Test
    fun `a date without an offset retains its calendar day and localizes the month`() {
        assertEquals("Jan 1, 2027", formatDeviceActivityTime("2027-01-01", Locale.US, zone))
        assertEquals("1 janv. 2027", formatDeviceActivityTime("2027-01-01", Locale.FRANCE, zone))
    }

    @Test
    fun `malformed device times do not appear on screen`() {
        assertNull(formatDeviceActivityTime("no timestamp", Locale.US, zone))
        assertNull(formatDeviceActivityTime("2027-02-30", Locale.US, zone))
    }
}
