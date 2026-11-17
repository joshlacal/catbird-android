// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 488e81363f56ece6a7801473eaaba1da655e63e9
// Source inputs SHA-256: 57100742e5163db4d7c2ff91b386b0179f34b5021cedcc252c7d0522da909656
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "488e81363f56ece6a7801473eaaba1da655e63e9"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "17f3912359894a5a2a02e49cecd9dab59e9b90a6392eb01278c48db85f6a3c22"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 34634584 a94537f8e3fc68396e817393ab21bdef9e385c9c35d3a33ed9e1823bf763beb3
armeabi-v7a 24875488 3990494e71f9b1a9764adbb8453258bcee3f39a275e2275366d837b8aae8822a
x86 37924812 701e9a33ec26be193ad9bd979c74afb2e330f115d0fb9dc97c7c0469d266a9ac
x86_64 36406360 6949a58315001cfce1f88f1d9f2545d65e723bc0ef5e7fe6af912c478a5131bd
"""
