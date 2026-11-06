// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4078ac996aef9f8d2964000162551045fdbde374
// Source inputs SHA-256: 98ea19433c95219b688dee2b6e40902342130494bac2895bda3640f6c55605e2
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "4078ac996aef9f8d2964000162551045fdbde374"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "4d4aa89d7332612fdf4262adbab93c5e0728eeae5e642991786d927e1bf22dd3"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29901896 97d848c39a466764b101e58aa0be6922e81ec9c11bf277bfc3047527bf03dfe5
armeabi-v7a 21241768 86769f9c855216b2ca54fbfc4bbc429e3e87acb1af6cce86dc80ac58122550cb
x86 31855900 79ec90391f7c5a6a5157d134f5df3cae7209ce5e6c8657d21ea85cd20badf5b2
x86_64 31167208 03bdffaa08af42aecb363139051fbe7577ad10a00904b3644531a074949e320d
"""
