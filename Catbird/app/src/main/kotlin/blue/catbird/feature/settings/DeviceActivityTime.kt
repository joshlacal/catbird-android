package blue.catbird.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import blue.catbird.R
import blue.catbird.mls.OwnDeviceLifecycleState
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun deviceActivitySubtitle(device: DeviceManagementDevice): String? {
    val (label, raw) =
        when {
            device.status == OwnDeviceLifecycleState.DORMANT && !device.dormantAt.isNullOrBlank() ->
                R.string.settings_detail_device_inactive_since to device.dormantAt
            !device.lastActiveAt.isNullOrBlank() -> R.string.settings_detail_device_last_active to device.lastActiveAt
            !device.registeredAt.isNullOrBlank() -> R.string.settings_detail_device_added to device.registeredAt
            else -> return null
        }
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val timestamp = remember(raw, locale, zone) { formatDeviceActivityTime(raw, locale, zone) }
    return timestamp?.let { stringResource(label, it) }
}

// Use local wall time and the time zone for instants. A date alone has no time or zone to convert.
internal fun formatDeviceActivityTime(
    raw: String,
    locale: Locale,
    zone: ZoneId,
): String? =
    try {
        val instant = OffsetDateTime.parse(raw).toInstant()
        DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.LONG)
            .withLocale(locale)
            .withZone(zone)
            .format(instant)
    } catch (_: DateTimeParseException) {
        val date = runCatching { LocalDate.parse(raw) }.getOrNull()
        date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    }
