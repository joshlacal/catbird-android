// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ f388a3f9ea427de82b4d6b40c0daf9d3ed903aee
// Source inputs SHA-256: 73b2e51ec0b46e29c80f9efdad2c0c70df6ee0d84f617e7f6a7b7fac27adccbf
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "f388a3f9ea427de82b4d6b40c0daf9d3ed903aee"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "ac9c6b4fb186ef4ecb7a6f684c491599617bde9a65f43de7fbc65a497ec163db"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 35047912 5f7c22a78861c34acafae4a9ea042d8de2053003af955669f6bf2eda4336b79a
armeabi-v7a 25104732 9b4709549b4ed4a6fc0a259b43f1d55a7fdf641181e13b1f7b1e5b6d765af7fc
x86 38358620 d6eb2bc9faaea4f85d0c0da9a46e7205388cbf59de6d9f49ec981f994397d22c
x86_64 37063128 b4b30f89d482c220c57f0c2b59bc38665a51abeae795f9784d994994bea958cf
"""
