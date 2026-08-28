// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 6c66c11e
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "6c66c11e"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8b118c61cfaad8152ff1db5bc49771e4f4073fb0ad43a1e2eed5059f8edc126a"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 35687624 059b17cc05e5eb4a10a50c4bfdb1bbeb3594522732f53f14860a1f4410140498
armeabi-v7a 26258944 aa1537a41ca389eb48b4f03e6663f0baea875da0d0a0b30f0d8ff0d2c6590e0d
x86 40163420 5a110909ee4cd46fba2c228e7bcb3ad16b8c74a022228d151ea83c99a9aa46cb
x86_64 37933728 42d4b79b24fccf5489e9f04fc20897048524e3195fcce1748b50b9dd832c27fb
"""
