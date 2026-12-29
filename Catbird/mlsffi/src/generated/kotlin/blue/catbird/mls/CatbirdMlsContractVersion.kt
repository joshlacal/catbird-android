// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ bb50d6c6300da3aca35b4a0f0c0d226b03a27a04
// Source inputs SHA-256: faf7198a0e5d77a83a8189fa0cbe56e9e30aab37f2aa8b63f5ef386d8b769220
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "bb50d6c6300da3aca35b4a0f0c0d226b03a27a04"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "21b969433d6b3f6fbc36b22ff2c6622b15ff8e236f7914ed4af54fc387cf802d"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 24723864 bfde6fb950c3fbd7eb5474cc430f866ac47ec5c215e74625ec5c8b4710e9ef10
armeabi-v7a 18094472 827a267ef5e45469e111abc33d017eb74977ecf1648c2ab5903f4d40399d72cd
x86 31394928 3a79b3715c64f4eb8c425d56e1d86ca6235f62294c39640b3bcff114ef9653e3
x86_64 29703248 8cb9060ee3c3413c46c7592986d8e4eef100f50a4af8344935d833b78043b29d
"""
