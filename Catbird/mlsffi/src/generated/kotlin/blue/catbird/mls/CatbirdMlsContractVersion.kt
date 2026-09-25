// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ b66b9506
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "b66b9506"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42621296 6ecd6997ab8b0103c6b7a3eb1906d97c1107c097b8d697f014f14010ed6791cd
armeabi-v7a 31781132 e063056bbd1fe3ba0072421373e74e5661884311cf9c8f95ea83138f3556be40
x86 49362064 bcec9786637711bfa4eafa14145e95ca01b822c9130f49991b7d396317389841
x86_64 45845208 698cf936b778d2347826576c44ff89ac444f43bda5e0fbc4400cb0310ef6d753
"""
