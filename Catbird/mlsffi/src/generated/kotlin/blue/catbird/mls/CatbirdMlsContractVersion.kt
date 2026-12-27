// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ e2522b89302e5d89bf5813d1ad9581fd94d7bf25
// Source inputs SHA-256: 95466a1328cf7a36ce1ca8d5b6b4809a1ea2a88a152715c1408ca5ba98140afb
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "e2522b89302e5d89bf5813d1ad9581fd94d7bf25"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "7b40765e42c37f9473b702b4d947630e08b94c998382cd67c6d3a0ecf4ded1be"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 23119512 5923f9fad77f0844c73865c5517ff63b9afef4fd0d3a359cb050450e9ca18a6c
armeabi-v7a 16833032 f2fe0fc7882aec6513cdb1cf4936e64212a8b9ea788173fbd3fc4163bfee4880
x86 29150064 d2757613e1cdd380ac75c44b180e1e2903d9ee3e8c6e1bb2096c600e05f393c1
x86_64 27717840 69dec8e16631b2405bd6b5a2f4e773d471d259fcfaa390cd5326afa5d032f8f1
"""
