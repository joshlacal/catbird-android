// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ e9f56c44878c0797b37724e425a02301649f8312
// Source inputs SHA-256: 216d78ad3436f6c94b3ac88c8b1a8bdfa0379111b0f7055bd98246ed52705234
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "e9f56c44878c0797b37724e425a02301649f8312"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "b79b9ae4865e7c7c7dec8d7c439e32c1227c7806b0486b851269ab962a58c87d"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29471880 8c83039ee3ab6fa813ca06d260cbe8c2cdce6410cf8dafc21e46378339e9679d
armeabi-v7a 21048204 f0ff33be5cdb6f554b25c97579c532ad109c19d5f5f366bc3b88342b6aebb0eb
x86 31416092 32601297b462884a23da06cc20b0b730bbde0fb514b6c2294d9e042fa98b1cd5
x86_64 30748800 d5cfb44fdcf3cb4573e2f0ebaffb1dcd916fdab6f9e796b82f606285ab961d0a
"""
