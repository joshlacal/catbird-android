// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 3c72ba3d
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "3c72ba3d"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8a683f7f5beb2c59c7f377127c1bb615bde59a51eeeb1c8901b31d52318e33d2"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42854536 3b90623e49eb5c3ea5bb46b7c847fe15029add0252346b68196431b1d01478ee
armeabi-v7a 32172952 ec75d490de61ca950195367cc7f90e49e169110dddc5ecd739ddb88a2a8ab09d
x86 49531984 17d46ee8054aa5e70cdf94e7572d145f04990f6c30714a8981af965666f868bb
x86_64 46011832 0e50001695afa94622e7511f6c5dc333ec6b1c4165810966aaff96ea14b7c7c6
"""
