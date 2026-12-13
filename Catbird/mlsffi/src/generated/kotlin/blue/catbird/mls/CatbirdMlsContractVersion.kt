// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 24e07b60755781b8a8465ac85575ab5ba902175b
// Source inputs SHA-256: 7853617e28051eff2143855d712b5c1e017016bb680aa415274e4e526342acba
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "24e07b60755781b8a8465ac85575ab5ba902175b"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "71659daaac888d148b476ab22a4b1d7f6976cf31617aba76a2f4b9b5ce5b630e"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 48316328 48b4470da3e5677e266b579661a57daa07dd32231b80007d9166c20c5cf034ac
armeabi-v7a 33667072 d58d84ed365277a0f7f5116dd6a8729f7cbbcc60d8fb4d60ae47fe1b51ba5a69
x86 55399916 99cc873616382fc0c1d02e09471a8fe94adf414acede5bf7d7419cf2ba7c2814
x86_64 50957888 489708a2dc8fbe8141f7fe0f1673a36e943e19e134b2b7d95c915c1c61f3b615
"""
