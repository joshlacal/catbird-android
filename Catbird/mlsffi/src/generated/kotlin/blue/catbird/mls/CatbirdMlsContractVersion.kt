// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 7aff644276aa1a8af3dee1811f22458105cac1a8
// Source inputs SHA-256: 73f3f0f00912b429b4c6a853eabac5d848d2a79a0a5d405d564903a50a56fc9a
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "7aff644276aa1a8af3dee1811f22458105cac1a8"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "0aa81b036d0739b1d745b93ed9264fcb23047d159c903d6970eba7d48b01a4e6"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 33890760 1c8e28460ff178b218a67c1c75bbc824f6dfc21b0f064949d9a51dbf3b9b9388
armeabi-v7a 24296380 d5713a5362d346d1c58c87d2f76af164915db241413d08b08b9cd1046fdeeb4d
x86 36951456 7ec87825458ef625c224de187fbf6e35b7591f528dba59194ca6db85728b3060
x86_64 35758888 8a37c31a96891e7b4f69d5b2ab5e3f97725959db2f22a2267b4a28d4b2069950
"""
