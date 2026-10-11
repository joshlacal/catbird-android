// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 06349f0b
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "06349f0b"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "6f3654f1547b239f4ef4d105fbcea41e6112d57863ab5e40a90922ab66e81351"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42893192 14a19f431f489c1b9e021e56f65d88cd2577782fbcadb8a4c556c18a00fa107a
armeabi-v7a 32056996 e0a99028247943ccc83efceb1c9d60a71643ea6b49f59bffedd913da0f6e79fa
x86 49591412 fbd543709ad3d17982185800abc9169ee7d6d0cd2e5146e9f03703d18c05397b
x86_64 46213536 08f8621b3d6cd7cd6c30b32547f0d635b1c5438e9c7a5252ce4688ce8320257f
"""
