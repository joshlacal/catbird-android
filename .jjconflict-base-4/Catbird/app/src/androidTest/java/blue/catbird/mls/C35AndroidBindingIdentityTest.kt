package blue.catbird.mls

import android.os.Build
import android.os.Process
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONObject

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * C35 Clause 1 — Android loaded JNI binding & native contract tests.
 *
 * Executes real UniFFI calls into libcatbird_mls.so to check native storage
 * capabilities and rejection of invalid identifiers across the JNI boundary.
 */
@RunWith(AndroidJUnit4::class)
class C35AndroidBindingIdentityTest {

    @Test
    fun testUniffiNativeBuildInfoAndCapabilitiesContract() {
        // Verify native SQLCipher pragma parameters and capabilities version contract
        val buildInfo = getFfiBuildInfo()
        assertTrue(
            "getFfiBuildInfo must verify native SQLCipher pragma contract, got: $buildInfo",
            buildInfo.contains("SQLCipher: plaintext_header=32, kdf_iter=256000, page_size=4096")
        )

        val capVersion = securityStorageCapabilitiesVersion().toInt()
        assertEquals(
            "securityStorageCapabilitiesVersion returned from native library must equal 3",
            3,
            capVersion
        )
    }

    @Test
    fun testNativeContractValidationRejection() {
        // 1. Valid conversation identifier passes native parsing without error
        val validConversationId = "018f3f6a-7b2c-4d91-8a5e-0f123456789a"
        chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, validConversationId)

        // 2. Consumer-visible rejection: invalid identifier must be rejected by native Rust validation gate
        val invalidConversationId = "not-a-valid-uuid-format"
        try {
            chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, invalidConversationId)
            fail("chatV2ValidateIdentifier must fail closed when passed an invalid conversation ID")
        } catch (e: ChatV2ValidationException) {
            // Proven: real native validation rejection crossed the JNI boundary
            assertNotNull("Rejection exception must provide diagnostic detail", e.message)
        }
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val apk = target.applicationInfo.sourceDir
        val nativeEntry = "lib/${Build.SUPPORTED_ABIS[0]}/libcatbird_mls.so"
        val packagedNativeSha = ZipFile(apk).use { zip ->
            val entry = zip.getEntry(nativeEntry)
            assertNotNull("installed app APK must contain its native binding", entry)
            sha256(zip.getInputStream(entry))
        }
        // Android maps uncompressed JNI entries from base.apk; a separate .so path is optional.
        val mappings = File("/proc/self/maps").readLines().filter { line ->
            (line.contains(apk) || line.contains("libcatbird_mls.so")) &&
                line.trim().split(Regex("\\s+")).getOrNull(1)?.contains('x') == true
        }
        assertTrue("instrumented process must map executable pages from the APK it called", mappings.isNotEmpty())
        val receipt = JSONObject()
            .put("runId", UUID.randomUUID().toString())
            .put("timestampMs", System.currentTimeMillis())
            .put("pid", Process.myPid())
            .put("targetPackage", target.packageName)
            .put("sourceApk", apk)
            .put("sourceApkSha256", File(apk).inputStream().use(::sha256))
            .put("mappedNative", mappings.first().trim())
            .put("packagedNativeSha256", packagedNativeSha)
            .put("buildInfo", getFfiBuildInfo())
            .put("storageCapabilitiesVersion", securityStorageCapabilitiesVersion().toInt())
            .put("validIdentifierAccepted", true)
            .put("invalidIdentifierRejected", true)
        target.openFileOutput("c35-native-runtime-receipt.json", 0).bufferedWriter().use {
            it.write(receipt.toString())
        }
        Log.i("C35NativeRuntime", receipt.toString())
    }


    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
