// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 22cabc25c543796415fda4473f04d387c1cc7c7e
// Source inputs SHA-256: ea0e29496de449fd50ae1fe445c7c3e3f787c5aa5911e40944c74db9e9213183
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "22cabc25c543796415fda4473f04d387c1cc7c7e"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "17f3912359894a5a2a02e49cecd9dab59e9b90a6392eb01278c48db85f6a3c22"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 34825168 944361cfb0cc7c1a525a343bf6a6f3517fd8e70d137e96e09ce47668170294bb
armeabi-v7a 24938896 6502f24df586f6e38a0f786a452db6ec4116ab822142bd496a0309e5928f5fdf
x86 38055428 5acb4b2e2fefa7ddbe72f878fafd8eba5055ee79d4efd40544280465195889bd
x86_64 36527880 1ebe1f45ab6f4ec03dfbfd2e67c00def3c5e3076d87a28e91de0352182bab9db
"""
