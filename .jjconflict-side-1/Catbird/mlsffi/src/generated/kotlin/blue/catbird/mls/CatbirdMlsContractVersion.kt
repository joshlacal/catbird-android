// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 35ed99c3
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "35ed99c3"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8b118c61cfaad8152ff1db5bc49771e4f4073fb0ad43a1e2eed5059f8edc126a"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 35433880 5ab948407ea6e86b0e107e27d131d78d272b4f7c810ce20f572f8cf896f40dd5
armeabi-v7a 26275120 fb49d3abe96cddaf9fabc0f613dd959eb92a582e1059151233db9e4e25a2ec37
x86 40246564 bf0aa6b0e613ab0a52db17c6c99b449019d0c19d77f6424e88d92fe6a5b74286
x86_64 37986136 af1e368894ff00975ae98cb02cc1634006e6d4886fc255cdbd36ba8fa2eb1188
"""
