// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4c58fa72c175dacc4b424af92ba211e11462b0eb
// Source inputs SHA-256: c176920cb2c9f278172d16b39c73cf61249edf27cdf4392f4810eeb349a162a2
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "4c58fa72c175dacc4b424af92ba211e11462b0eb"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "782429cfbc372955962d3caab0df81bb39a1eb24d5bb8c989217909c1f3c3439"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 23130064 26e47552e6e878a9d6df5ecf23e1d82ba3872912503a47d5b7f2ee3bdfb76a25
armeabi-v7a 16127872 610ad4825f8bdba4068708afb05e4831a68877ff04e3b49daed642f446fa54d8
x86 23518056 c72d28eb1beea860d0e033fadbe1ee9523d2114551a67e3c737d6794646046a0
x86_64 23582984 33d1f71192539e421dbf3447fc6c0a6c6f3e1ffbf78ccd0a465498b8e4a95cf8
"""
