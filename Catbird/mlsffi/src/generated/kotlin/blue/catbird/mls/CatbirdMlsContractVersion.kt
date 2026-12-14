// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 8803f1d720557726a80367b77dddaa26dda4bf7b
// Source inputs SHA-256: 7ac95b00e5c123181e2d2732f639a267e0bf60ff5f865b09eedf1c4c4261f228
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "8803f1d720557726a80367b77dddaa26dda4bf7b"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "6409db85fabd7f9b8702111a5966d2acd5e171b313b9c1e5402ec581701eef8f"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 48696112 690095767bb2fc717f478db3a0c1b0f765324bfe289657a04046681d00e102c7
armeabi-v7a 33983176 a409064a39889d74254f659c4467a5f5ce9379fbd1bc28b2a353b5407bb7a6f6
x86 56017184 c740f6b5e062bf4f889a89a2aed5553ee396053a90e5c37375892daef33bc847
x86_64 51505080 48f2cf8e8369c799026583b773b9712fe3b733e58a32cdb811420117d435b361
"""
