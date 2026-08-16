// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: /Users/joshlacalamito/Developer/Catbird+Petrel/catbird-mls-ffi-c7ed @ c7edab04
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 1

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "c7edab04"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "c228440e67f32dfe2fcaf85559ad0e7cc72c1fb7e27092400bf938be2c813ead"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 496354776 60b4fc24b3782dce1300a9fecf9d125d9385b8b44e93bde68efa3e2352b986a6
armeabi-v7a 386734620 f8ee1744289416db261f456e04488e92871f45dd5215128823aec811639c7c3a
x86 381437752 72d956831eb386f886cc1f3e50802b762bc6b33cc0a8409c5a1b9cdf52d7953f
x86_64 481695384 4599804f86277b87108fe4867ac55ed790a8f8fae1fd07f7e1aa00f57d39c08f
"""
