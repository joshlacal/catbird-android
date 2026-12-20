// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ fb0c9c6071aeb4fa71a4bd88d2c43c8423c10d03
// Source inputs SHA-256: 8f4fe904a68942793a13c2f53a144332a3982614f5cc4800189eab83386cc99e
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "fb0c9c6071aeb4fa71a4bd88d2c43c8423c10d03"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "0c0b02ef6cdba3230ac2b02f5a2c7cb64c90ae4afbb9500682787fb80ca5c4be"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 49915704 218e6cf5d11c77e0e19f35b577708414bf64fd9bbfa59b4d4d7c0f8884bb3fd2
armeabi-v7a 34690232 b56b9773c673f38f6f64b33449a7f04b72a6d92d2f8092a042964e7f7bde6e4b
x86 57331416 ea9717cfc856a23737f08a7e9d19a43e9a09a3bd45e3af093d54e46ea110d2bd
x86_64 52588256 4db5e34d58a24282f557b2c6e934788244105def2e326784b91453f647d5d279
"""
