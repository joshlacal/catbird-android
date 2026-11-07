// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ bb43b95853d6e95d5181323f326a7e81dd194540
// Source inputs SHA-256: 1018c7f942de1921d10a4cc8a1b5b0c7606559c931741f50e53b95feb1f81fe1
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "bb43b95853d6e95d5181323f326a7e81dd194540"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "4d4aa89d7332612fdf4262adbab93c5e0728eeae5e642991786d927e1bf22dd3"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29888192 0bb188431a671b5684cde71c2719dcb5c17afa17230cd02e4d60ee23b4399e8b
armeabi-v7a 21295384 9d06180a5443ddf4927fdc850ade901bdc5c41c2a0715a3de34730d5b21d21f0
x86 31829844 ee670388402764d611f89f24d0ba3e380ab72671e994b8a62f8d7277e1f2fccc
x86_64 31235448 a065acbf5ffdb6effeb280dcb74eecc21ff5cd152dbce41ecb03bc2b5421f5a7
"""
