// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 899fd9b3
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "899fd9b3"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "dc21ef1afc4ba022cc16b6b965dc04daf18d19ed5f3d87b56d19033c388b5eed"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 47856864 6cc12d9e23321f081cbf3bf52fed09855cfdee572321ec53ad428c70845cd76c
armeabi-v7a 35388360 8528e44d73d395f240778867137eda5b827c214fa0a2a9c8858a0acaad9c7b72
x86 54572544 67f88b6c4832dd3b6493dd12c3f2f932e7bdc31b4da65cbc152ee8f235653010
x86_64 51320616 05c8744e6aed6ff9aea12c012d37cb0bd802a2f93f99b2c7c5f8ab013655ac9c
"""
