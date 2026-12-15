// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 17f7f9f56e8060113ee6da42c4fb78447cacc24c
// Source inputs SHA-256: fe6886bd32c5bd32ad79dd5a86db590f0c8736f272af20de47152ee4983cdcb7
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "17f7f9f56e8060113ee6da42c4fb78447cacc24c"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "6409db85fabd7f9b8702111a5966d2acd5e171b313b9c1e5402ec581701eef8f"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 49306160 7bc21af0174bd9cb86fdb1cc1efa08768b86325bfc3e71107f140fb65c0cfe80
armeabi-v7a 34342712 225ece547d665084ace1bc07c14505cced12a9f237260a5ba6985319781fd277
x86 56762860 60f1027b8bb28d0b752c6b315d00c2574aaa8bf795d059f65f08c6c33f7f26ea
x86_64 52308816 fffac99ed28b3ea7f6af56b6b3aa48a8c28dcf2de270b1c69c033581d4edb63c
"""
