// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4164c4bf
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "4164c4bf"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "5d0fb553352f4e3c9a432d4f960fdcfe0acb296a7ef395e91e69e40444876e7b"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 34391800 0abe33e26cd608d8f911a028cbf0a1123bd372b606b488ce64159eae7ac58971
armeabi-v7a 24959660 51f8f7d169d80b2e810294af6bd4e01fb1818a370cbf7c231c90aab7066c4d59
x86 37758332 3487e592b4b7a34aa35098803ed53ff9929ed1b9fb929c77cbafe0fc6f3c45b1
x86_64 36245384 f1e5123c7d2448ecca819499e85e727f533d058173c451957d3e9d04484860d3
"""
