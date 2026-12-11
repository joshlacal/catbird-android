package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValueDefinition
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValueDefinitionStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelDefsTest {
    private val labelerDid = "did:plc:labeler123"

    @Test
    fun empty_defs_returns_empty_map() {
        val result = interpretPolicies(labelerDid = labelerDid, defs = emptyList(), currentLocale = "en")
        assertTrue(result.isEmpty())
    }

    @Test
    fun maps_blurs_case_insensitively_with_none_fallback() {
        val defs =
            listOf(
                definition(identifier = "content-lower", blurs = "content"),
                definition(identifier = "content-mixed", blurs = "CoNtEnT"),
                definition(identifier = "media-lower", blurs = "media"),
                definition(identifier = "media-upper", blurs = "MEDIA"),
                definition(identifier = "unknown-blurs", blurs = "unexpected"),
                definition(identifier = "blank-blurs", blurs = ""),
            )

        val result = interpretPolicies(labelerDid = labelerDid, defs = defs, currentLocale = "en")

        assertEquals(LabelBlurs.CONTENT, result.getValue("content-lower").blurs)
        assertEquals(LabelBlurs.CONTENT, result.getValue("content-mixed").blurs)
        assertEquals(LabelBlurs.MEDIA, result.getValue("media-lower").blurs)
        assertEquals(LabelBlurs.MEDIA, result.getValue("media-upper").blurs)
        assertEquals(LabelBlurs.NONE, result.getValue("unknown-blurs").blurs)
        assertEquals(LabelBlurs.NONE, result.getValue("blank-blurs").blurs)
    }

    @Test
    fun maps_severity_case_insensitively_with_none_fallback() {
        val defs =
            listOf(
                definition(identifier = "alert-lower", severity = "alert"),
                definition(identifier = "alert-upper", severity = "ALERT"),
                definition(identifier = "inform-lower", severity = "inform"),
                definition(identifier = "inform-mixed", severity = "InFoRm"),
                definition(identifier = "unknown-severity", severity = "critical"),
                definition(identifier = "blank-severity", severity = ""),
            )

        val result = interpretPolicies(labelerDid = labelerDid, defs = defs, currentLocale = "en")

        assertEquals(LabelSeverity.ALERT, result.getValue("alert-lower").severity)
        assertEquals(LabelSeverity.ALERT, result.getValue("alert-upper").severity)
        assertEquals(LabelSeverity.INFORM, result.getValue("inform-lower").severity)
        assertEquals(LabelSeverity.INFORM, result.getValue("inform-mixed").severity)
        assertEquals(LabelSeverity.NONE, result.getValue("unknown-severity").severity)
        assertEquals(LabelSeverity.NONE, result.getValue("blank-severity").severity)
    }

    @Test
    fun maps_default_setting_case_insensitively_with_warn_fallback() {
        val defs =
            listOf(
                definition(identifier = "ignore-lower", defaultSetting = "ignore"),
                definition(identifier = "ignore-upper", defaultSetting = "IGNORE"),
                definition(identifier = "warn-lower", defaultSetting = "warn"),
                definition(identifier = "warn-mixed", defaultSetting = "WaRn"),
                definition(identifier = "hide-lower", defaultSetting = "hide"),
                definition(identifier = "hide-upper", defaultSetting = "HIDE"),
                definition(identifier = "null-default", defaultSetting = null),
                definition(identifier = "unknown-default", defaultSetting = "block"),
            )

        val result = interpretPolicies(labelerDid = labelerDid, defs = defs, currentLocale = "en")

        assertEquals(LabelPreference.IGNORE, result.getValue("ignore-lower").defaultSetting)
        assertEquals(LabelPreference.IGNORE, result.getValue("ignore-upper").defaultSetting)
        assertEquals(LabelPreference.WARN, result.getValue("warn-lower").defaultSetting)
        assertEquals(LabelPreference.WARN, result.getValue("warn-mixed").defaultSetting)
        assertEquals(LabelPreference.HIDE, result.getValue("hide-lower").defaultSetting)
        assertEquals(LabelPreference.HIDE, result.getValue("hide-upper").defaultSetting)
        assertEquals(LabelPreference.WARN, result.getValue("null-default").defaultSetting)
        assertEquals(LabelPreference.WARN, result.getValue("unknown-default").defaultSetting)
    }

    @Test
    fun sets_adult_only_configurable_and_defined_by() {
        val defs =
            listOf(
                definition(identifier = "adult-true", adultOnly = true),
                definition(identifier = "adult-false", adultOnly = false),
                definition(identifier = "adult-null", adultOnly = null),
            )

        val result = interpretPolicies(labelerDid = labelerDid, defs = defs, currentLocale = "en")

        val adultTrue = result.getValue("adult-true")
        assertTrue(adultTrue.adultOnly)
        assertTrue(adultTrue.configurable)
        assertEquals(labelerDid, adultTrue.definedBy)

        val adultFalse = result.getValue("adult-false")
        assertFalse(adultFalse.adultOnly)
        assertTrue(adultFalse.configurable)
        assertEquals(labelerDid, adultFalse.definedBy)

        val adultNull = result.getValue("adult-null")
        assertFalse(adultNull.adultOnly)
        assertTrue(adultNull.configurable)
        assertEquals(labelerDid, adultNull.definedBy)
    }

    @Test
    fun resolves_locales_in_fallback_order_current_then_en_then_first_then_null() {
        val defs =
            listOf(
                definition(
                    identifier = "matches-current-locale",
                    locales =
                        listOf(
                            localeString("en", "English Name", "English Description"),
                            localeString("fr", "Nom Francais", "Description Francaise"),
                        ),
                ),
                definition(
                    identifier = "falls-back-to-en",
                    locales =
                        listOf(
                            localeString("de", "Deutscher Name", "Deutsche Beschreibung"),
                            localeString("en", "English Fallback", "English Fallback Description"),
                        ),
                ),
                definition(
                    identifier = "falls-back-to-first",
                    locales =
                        listOf(
                            localeString("ja", "Japanese Name", "Japanese Description"),
                            localeString("es", "Spanish Name", "Spanish Description"),
                        ),
                ),
                definition(
                    identifier = "empty-locales",
                    locales = emptyList(),
                ),
            )

        val result = interpretPolicies(labelerDid = labelerDid, defs = defs, currentLocale = "FR")

        val current = result.getValue("matches-current-locale")
        assertEquals("Nom Francais", current.localizedName)
        assertEquals("Description Francaise", current.localizedDescription)

        val english = result.getValue("falls-back-to-en")
        assertEquals("English Fallback", english.localizedName)
        assertEquals("English Fallback Description", english.localizedDescription)

        val first = result.getValue("falls-back-to-first")
        assertEquals("Japanese Name", first.localizedName)
        assertEquals("Japanese Description", first.localizedDescription)

        val empty = result.getValue("empty-locales")
        assertNull(empty.localizedName)
        assertNull(empty.localizedDescription)
    }

    @Test
    fun duplicate_identifiers_use_last_write_wins_and_preserve_insertion_order() {
        val defs =
            listOf(
                definition(
                    identifier = "dup-label",
                    blurs = "content",
                    severity = "inform",
                    defaultSetting = "warn",
                    adultOnly = false,
                    locales = listOf(localeString("en", "First Name", "First Description")),
                ),
                definition(
                    identifier = "other-label",
                    blurs = "none",
                    severity = "none",
                    defaultSetting = "ignore",
                ),
                definition(
                    identifier = "dup-label",
                    blurs = "media",
                    severity = "alert",
                    defaultSetting = "hide",
                    adultOnly = true,
                    locales = listOf(localeString("en", "Second Name", "Second Description")),
                ),
            )

        val result = interpretPolicies(labelerDid = labelerDid, defs = defs, currentLocale = "en")

        assertEquals(listOf("dup-label", "other-label"), result.keys.toList())
        val updated = result.getValue("dup-label")
        assertEquals(LabelBlurs.MEDIA, updated.blurs)
        assertEquals(LabelSeverity.ALERT, updated.severity)
        assertEquals(LabelPreference.HIDE, updated.defaultSetting)
        assertTrue(updated.adultOnly)
        assertEquals("Second Name", updated.localizedName)
        assertEquals("Second Description", updated.localizedDescription)
    }

    private fun definition(
        identifier: String,
        severity: String = "inform",
        blurs: String = "content",
        defaultSetting: String? = "warn",
        adultOnly: Boolean? = false,
        locales: List<ComAtprotoLabelDefsLabelValueDefinitionStrings> = emptyList(),
    ): ComAtprotoLabelDefsLabelValueDefinition =
        ComAtprotoLabelDefsLabelValueDefinition(
            identifier = identifier,
            severity = severity,
            blurs = blurs,
            defaultSetting = defaultSetting,
            adultOnly = adultOnly,
            locales = locales,
        )

    private fun localeString(
        lang: String,
        name: String,
        description: String,
    ): ComAtprotoLabelDefsLabelValueDefinitionStrings =
        ComAtprotoLabelDefsLabelValueDefinitionStrings(
            lang = Language(lang),
            name = name,
            description = description,
        )
}
