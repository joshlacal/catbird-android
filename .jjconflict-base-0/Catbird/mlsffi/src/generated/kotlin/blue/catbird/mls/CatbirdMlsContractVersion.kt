// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 67b007901061a356fc94b16d81a5cb6d5d0e2c54
// Source inputs SHA-256: cf64eecd9783ce62d4f32abc003ee10dc17b34f8f4c6be595495cdd9363410de
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "67b007901061a356fc94b16d81a5cb6d5d0e2c54"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "b79b9ae4865e7c7c7dec8d7c439e32c1227c7806b0486b851269ab962a58c87d"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29475248 7f3ece3a89996f684f3f222c415efda80e8502324ee86acc26449df20a516379
armeabi-v7a 21046644 ab10e2887a9d0d306b60a75d703a85035e53edd89be574876bad1dab235fb0e9
x86 31429868 ab12378e7bdeb9f633d6fdec6414bf0d5eeb7d0088ba5df6246dbff1bf061fcf
x86_64 30745696 504d78d13a34b057c2ec8bc4147a9fb5f2a047a399b44ae8c27a32ab86d202eb
"""
