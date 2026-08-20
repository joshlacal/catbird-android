// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: /Users/joshlacalamito/Developer/Catbird+Petrel/.codex-workspaces/mls-v2-standard-appview-20260820/catbird-mls @ 757fca59
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "757fca59"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "82784e820dee099a0d94c8a3b0ec940b11dbe707f34f9813e168eb2f43cae33e"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 522059528 daca7ad3d8680ceef685282b6045f1a9529bf8cd027a0ac8a29e91ef44b4bc7c
armeabi-v7a 406973028 b89a5c590fed04f7a1c55d9bb642551e0668edcffba098b8eac78fd9f6219057
x86 403138136 2da7490af9168e5428b4b2cd0f4e114cdcaa20b075870d241c9deae1f43b71fc
x86_64 508394560 67094c95fa6266f69187c242511c25f8fa87476001e5496c6b2add53a3302354
"""
