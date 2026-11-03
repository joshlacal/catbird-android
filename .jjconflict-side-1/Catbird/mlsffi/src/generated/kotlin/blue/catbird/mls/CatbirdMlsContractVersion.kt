// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 798ea4767c23f290034727da3dc31ba9e029bd9e
// Source inputs SHA-256: 2d04b2080242a603b3f195747d684ab8e54733eb03b9130b6af3004f789bc775
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "798ea4767c23f290034727da3dc31ba9e029bd9e"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "b79b9ae4865e7c7c7dec8d7c439e32c1227c7806b0486b851269ab962a58c87d"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29342960 ccaaa582f29ce5fffd1cee675bb04fb286ceb811b53363056e3982c292073491
armeabi-v7a 20957652 a17979a7969a8ae7339e0e73c36db1dcba3aaa4cbbdd3351a0e15359020dc63f
x86 31239272 32bbc3371c7f21d94a1f6e15eef9e1009bbc3233d3450a34d25ce8b414630660
x86_64 30526896 98b291cf529afd42956deb1e67f46bc6ac0b8670185602ed3d50aeebe717ed55
"""
