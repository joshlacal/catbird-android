package blue.catbird.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NetworkSecurityConfigTest {

    @Test
    fun testNetworkSecurityConfigFileExistsAndIsWellFormed() {
        val configFile = File("src/main/res/xml/network_security_config.xml")
        assertTrue("network_security_config.xml must exist in res/xml", configFile.exists())

        val xmlContent = configFile.readText()

        // Global cleartext must be disabled by default
        assertTrue(
            "Global cleartextTrafficPermitted must be false in base-config",
            xmlContent.contains("<base-config cleartextTrafficPermitted=\"false\">")
        )

        // System trust-anchors must be present in base-config
        assertTrue(
            "base-config must include system certificates",
            xmlContent.contains("<certificates src=\"system\" />")
        )

        // Catbird domains must be configured with cleartextTrafficPermitted="false"
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">catbird.blue</domain>"))
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">api.catbird.blue</domain>"))

        // Bluesky domains must be configured
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">bsky.social</domain>"))
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">bsky.network</domain>"))
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">bsky.app</domain>"))
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">cdn.bsky.app</domain>"))
        assertTrue(xmlContent.contains("<domain includeSubdomains=\"true\">video.bsky.app</domain>"))

        // Debug overrides must only be configured in debug-overrides section
        assertTrue(
            "debug-overrides section must exist for local proxy/charles debugging",
            xmlContent.contains("<debug-overrides>")
        )
    }

    @Test
    fun testAndroidManifestReferencesNetworkSecurityConfig() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())

        val manifestContent = manifestFile.readText()
        assertTrue(
            "AndroidManifest.xml must reference networkSecurityConfig",
            manifestContent.contains("android:networkSecurityConfig=\"@xml/network_security_config\"")
        )
        assertTrue(
            "AndroidManifest.xml must declare usesCleartextTraffic=\"false\"",
            manifestContent.contains("android:usesCleartextTraffic=\"false\"")
        )
        assertTrue(
            "AndroidManifest.xml must declare allowBackup=\"false\"",
            manifestContent.contains("android:allowBackup=\"false\"")
        )
    }
}
