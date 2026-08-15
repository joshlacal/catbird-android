// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: /Users/joshlacalamito/Developer/Catbird+Petrel/catbird-mls-version-export-ws @ f104b291
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "f104b291"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "ce2dc479d2a77a4116e07240c4e5265afe011ee82b7b2156ef180bf8cf3073e4"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 479196104 664e2257f60364fcd4c597ed6fb6748e2fd5d357e7dad80fb5bf0215f8940775
armeabi-v7a 371460740 f6ffe033fddb80bf16834011b35b054c567d9130ed870a134bcdc618ddb4750b
x86 369437604 bc927d46f695ae4c78c60df266126e364c4b7dec25f8ff603aa96ffbfd752280
x86_64 459230648 ca8e8ed47eae0a328b604664bcb530e63207405de05f62e0b3d681adca5cfc3d
"""
