// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ d21a6c5460f4ad8d06c350149d4483a1a975ee6c
// Source inputs SHA-256: 0d1a20d3f3167f3a47d2648f91fc26056a3b10d08eb4c3fa9a04f53a9e406053
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "d21a6c5460f4ad8d06c350149d4483a1a975ee6c"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "e7b9dd1e817432ef8d1500da3e8c4fd9c95acf16f67159d37289b181527acbf7"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 24359320 32a4552df2e5081a019542126ac67b542a6d9d7792a3ea6add36242c51301ff3
armeabi-v7a 17826696 50baaf671a9a776e6e40b77bcf96afa2d8fd9e9450a2e427306fccd79bc6b90b
x86 30808176 2fa76c5f0c129e429417d42f5ced908f7d2ab9257cf497d789441890af703075
x86_64 29209040 33499b79fa4c85ec89209220fc8b12b0eccbdf24161cc2265c99b5764087b84b
"""
