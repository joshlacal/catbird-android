// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ f34a99b5
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "f34a99b5"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42645312 7ce28a7e59faa5c272f881cfe7631e8ef026631717c17c9adbf4cea9fcdf5df5
armeabi-v7a 31784496 757117ba164b0e4079bceda1d6bc8030bae740269e6c4d8a63d3581962f8a3d6
x86 49378756 2e4966f2a569e2155e0d2766df9b0c813fb0c3b73d18caaefd43cca3bc75080a
x86_64 45778984 96e083962af85a8bae6f6bcfec1a7ae512632b5290f2eb54f3391c7694afe37a
"""
