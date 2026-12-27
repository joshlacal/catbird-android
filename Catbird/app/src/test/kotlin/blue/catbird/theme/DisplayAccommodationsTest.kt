package blue.catbird.theme

import blue.catbird.data.settings.UiPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayAccommodationsTest {
    @Test
    fun reducedMotionIsAdditiveAcrossSystemAppAndNestedThemes() {
        val defaults = UiPreferences()
        assertFalse(defaults.resolveAccessibility(false, 0f).reduceMotion)
        assertTrue(defaults.resolveAccessibility(true, 0f, reduceMotionOverride = false).reduceMotion)
        assertTrue(defaults.resolveAccessibility(false, 0f, reduceMotionOverride = true).reduceMotion)
        val app = defaults.copy(reduceMotion = true)
        val parent = app.resolveAccessibility(false, 0f, reduceMotionOverride = false)
        assertTrue(parent.reduceMotion)
        assertFalse(parent.systemReduceMotion)
        assertTrue(defaults.resolveAccessibility(false, 0f, inherited = parent).reduceMotion)
    }

    @Test
    fun contrastRetainsSystemStrengthUntilTheAppRequestsMaximum() {
        val defaults = UiPreferences()
        assertEquals(0f, defaults.effectiveContrast(-0.5f), 0f)
        assertEquals(0f, defaults.effectiveContrast(0f), 0f)
        assertEquals(0.5f, defaults.effectiveContrast(0.5f), 0f)
        assertEquals(1f, defaults.effectiveContrast(1f), 0f)
        val high = defaults.copy(increaseContrast = true)
        assertEquals(1f, high.effectiveContrast(0f), 0f)
        assertEquals(1f, high.effectiveContrast(0.5f), 0f)
        assertEquals(1f, high.effectiveContrast(1f), 0f)
    }
}
