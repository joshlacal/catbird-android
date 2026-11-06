// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ b3c40d05baf512c5093db8615abe66bbb90941ee
// Source inputs SHA-256: d52e573d90bc9668d4cf63eeb77367059113d10e3fc492ce7e86f9639d500592
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "b3c40d05baf512c5093db8615abe66bbb90941ee"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "b79b9ae4865e7c7c7dec8d7c439e32c1227c7806b0486b851269ab962a58c87d"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29433216 f7c24a2a07ccbe6c6ce7ccd849e94f951824ab43420da36cd9706dd34f0654bc
armeabi-v7a 21046508 7d4f87d169c1eb8b4d9137dc08976975e7f3eb4bb827926c5d209266e50a00bd
x86 31407064 e5f12e11a0a1721e3d35904ef4dd8e5a72cb3e4421b3280ba13b23dbf51a78f4
x86_64 30662552 b099858cdd8cd9fd7bce07664447daf504c2c91e5459111fa6f1e32c293e889f
"""
