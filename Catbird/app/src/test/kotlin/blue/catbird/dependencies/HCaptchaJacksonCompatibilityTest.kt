package blue.catbird.dependencies

import com.fasterxml.jackson.databind.ObjectMapper
import com.hcaptcha.sdk.HCaptchaConfig
import com.hcaptcha.sdk.HCaptchaSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Ensures the upgraded Jackson runtime preserves hCaptcha's browser configuration contract. */
class HCaptchaJacksonCompatibilityTest {
    @Test
    fun serializesChallengeSettingsWithoutSdkOnlyFields() {
        val config = HCaptchaConfig.builder()
            .siteKey("10000000-ffff-ffff-ffff-000000000001")
            .locale("en")
            .size(HCaptchaSize.INVISIBLE)
            .build()
        val mapper = ObjectMapper()
        val json = mapper.readTree(mapper.writeValueAsBytes(config))

        assertEquals(config.siteKey, json.get("siteKey").asText())
        assertEquals("en", json.get("locale").asText())
        assertEquals("invisible", json.get("size").asText())
        assertFalse(json.has("apiEndpoint"))
        assertFalse(json.has("renderMode"))
        assertFalse(json.has("retryPredicate"))
    }
}
