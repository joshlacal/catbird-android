// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 5e555fcd
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "5e555fcd"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42624592 53c50ad377966626c59f1a3fec8c22a72b1d2253510fe1a2de3ef203719be66b
armeabi-v7a 31751940 eece93b4a2a8cdf217c9b9a9740c056e541487e1f4e345a7af5454fd9680f4b6
x86 49281816 cf4f8dc32dc94bed43609255188fd2933d8df3cbc1c0afd6da55a5511bdec3c9
x86_64 45853952 aa45b90adffe39848fca7dbfac36254aa9f0598048e233372cad6beb1521d786
"""
