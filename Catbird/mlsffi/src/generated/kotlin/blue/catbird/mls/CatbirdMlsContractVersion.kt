// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4b5d79ba2cad0fa6e96d38521d3957d8d1525d05
// Source inputs SHA-256: 36aa8b9ac02739f00550b938080d77df193600dc2a4dc40687a7ad6d65f9b477
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "4b5d79ba2cad0fa6e96d38521d3957d8d1525d05"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "a95f7d4342eeb25cf5cd2631e4b183f207d51f9d18c76c2c79deba6c0bab3272"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 26457624 f7506bca03f80c151be076af580422318f042d6df28dd1f2d5f7e93fdc969fff
armeabi-v7a 19292912 41df1c40b112a0c7a46d662c80279aa8f54687c6f9c455a0aae0e5cd584e1816
x86 33400868 23828a0bd75db0a02d2878ece2f69e090e36174d72002dd7de33b91b312abbb5
x86_64 31917336 e69881e2ba24615678ad2f0412a914f64739c4ba91ce79e686dce0403345e75e
"""
