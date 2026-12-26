package blue.catbird.theme

import blue.catbird.data.settings.UiPreferences

/** App choices add accommodations. Turning one off must never undo a system choice. */
internal fun UiPreferences.resolveAccessibility(
    systemReduceMotion: Boolean,
    systemContrast: Float,
    inherited: AccessibilityPreferences? = null,
    reduceMotionOverride: Boolean? = null,
): AccessibilityPreferences =
    AccessibilityPreferences(
        largeAltBadgeEnabled = inherited?.largeAltBadgeEnabled ?: largeAltBadgeEnabled,
        hapticsDisabled = inherited?.hapticsDisabled ?: hapticsDisabled,
        interfaceSoundsEnabled = inherited?.interfaceSoundsEnabled ?: interfaceSoundsEnabled,
        reduceMotion = systemReduceMotion || reduceMotion || inherited?.reduceMotion == true || reduceMotionOverride == true,
        systemReduceMotion = systemReduceMotion,
        systemContrast = systemContrast,
    )

internal fun UiPreferences.effectiveContrast(systemContrast: Float): Float = if (increaseContrast) 1f else systemContrast.coerceIn(0f, 1f)
