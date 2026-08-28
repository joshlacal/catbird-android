package blue.catbird.mls

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build-time backstop for the one failure mode the runtime checksum gate only
 * catches after the APK has shipped.
 *
 * WHAT WENT WRONG (2026-08-15): catbird-mls advanced by a change that added no
 * exported item — a doc comment on `mark_reset_pending` plus test code. By the
 * usual reasoning ("the FFI surface didn't move") regenerating looked
 * skippable. But UniFFI folds a callback method's docstring into its metadata
 * checksum, so the expected value moved 60873 -> 45552. Bindings from the older
 * revision against the newer .so make `uniffiCheckApiChecksums` throw
 * "UniFFI API checksum mismatch" at library init — on device, at MLS startup —
 * while every JVM unit test stays green, because unit tests never load the .so.
 *
 * WHAT THIS TEST PROVES: the checked-in catbird_mls.kt and all four
 * libcatbird_mls.so files are byte-identical to the artifacts that one recorded
 * regenerate.sh invocation produced together. It therefore fails on a
 * hand-copied half, a partially applied merge, a stale .so left behind by an
 * interrupted sync, or bindings refreshed without their natives.
 *
 * WHAT THIS TEST CANNOT PROVE: that the .so's compiled-in UniFFI checksums
 * equal the values catbird_mls.kt asserts. Only loading the library proves
 * that, and the JVM test runtime cannot load it. This is a provenance check —
 * "these files came from one build" — not a semantic one: it catches the
 * mechanism by which the pair gets split (a human replacing one half), not the
 * mismatch itself. It is also only as honest as the emitter's
 * single-invocation guard, which is why emit-contract-version.sh refuses to run
 * outside regenerate.sh — otherwise a stale tree could be re-stamped with its
 * own fingerprints and blessed.
 *
 * It equally does not prove that CATBIRD_MLS_SOURCE_REVISION is the revision
 * the release train cuts from. That remains a human/CI pin.
 */
class MlsffiArtifactCoherenceTest {

    private val regenHint =
        "Re-run: cd android/Catbird/mlsffi && " +
            "CATBIRD_MLS_DIR=<pinned catbird-mls checkout> ./regenerate.sh"

    private fun mlsffiDir(): File =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .map { File(it, "mlsffi") }
            .firstOrNull { it.isDirectory }
            ?: error("could not locate the mlsffi module from ${System.getProperty("user.dir")}")

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { stream ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun `generated bindings are the ones the recorded regen produced`() {
        val bindings = File(mlsffiDir(), "src/main/kotlin/blue/catbird/mls/catbird_mls.kt")
        assertTrue("missing generated bindings at $bindings", bindings.isFile)
        assertEquals(
            "catbird_mls.kt has drifted from the regen that emitted " +
                "CATBIRD_MLS_BINDINGS_SHA256 (source revision $CATBIRD_MLS_SOURCE_REVISION). " +
                "The bindings and the .so files are ONE atomic pair from ONE catbird-mls " +
                "revision; a mismatch here means half the pair was replaced by hand. $regenHint",
            CATBIRD_MLS_BINDINGS_SHA256,
            bindings.sha256(),
        )
    }

    @Test
    fun `every packaged native library matches the recorded regen`() {
        val entries = CATBIRD_MLS_JNILIBS_MANIFEST.trim().lines()
            .filter { it.isNotBlank() }
            .map { line ->
                val parts = line.trim().split(" ")
                assertEquals("malformed jniLibs manifest line: $line", 3, parts.size)
                Triple(parts[0], parts[1].toLong(), parts[2])
            }
        assertEquals("expected all four ABIs in the recorded manifest", 4, entries.size)

        entries.forEach { (abi, expectedSize, expectedSha) ->
            val so = File(mlsffiDir(), "src/main/jniLibs/$abi/libcatbird_mls.so")
            assertTrue("missing $abi native library at $so", so.isFile)
            // Size first: a cheap, readable failure ahead of the ~480 MB hash.
            assertEquals(
                "$abi libcatbird_mls.so size differs from the recorded regen. $regenHint",
                expectedSize,
                so.length(),
            )
            assertEquals(
                "$abi libcatbird_mls.so content differs from the regen that produced the " +
                    "checked-in bindings (source revision $CATBIRD_MLS_SOURCE_REVISION). " +
                    "Shipping this pair risks a UniFFI checksum mismatch at MLS init on " +
                    "device, which no other test in this suite can catch. $regenHint",
                expectedSha,
                so.sha256(),
            )
        }
    }
}
