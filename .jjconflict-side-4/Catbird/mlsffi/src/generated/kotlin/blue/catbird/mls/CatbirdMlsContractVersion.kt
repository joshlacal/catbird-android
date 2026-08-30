// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ c8343883
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "c8343883"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8b118c61cfaad8152ff1db5bc49771e4f4073fb0ad43a1e2eed5059f8edc126a"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 35792608 ec4ee5542b0b5a44ac6c6171472aefbfafe2c9950b72d8d602740a99a1e6f5c1
armeabi-v7a 26491248 da9b08e0a71ba2b8b84aae96c85bfb05e3381901bad5dcd14dccf90b8111ee7d
x86 40296020 7311887426e32f0f538f45a4c2f2beaf33d4dc460a84b4c477895810680ceea6
x86_64 38152664 0df7d7e9c396acd45f4b9dff80eaa835a3d36d0898dda0affe07b8030193504e
"""
