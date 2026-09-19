// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 06d51617
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "06d51617"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 43407128 25b04aec6756007848c450e400d7b240caa0ab271e4e3f2715a856d3d69038fb
armeabi-v7a 32411540 100d8d9610dcfe316800c2d7f0af82aaca61e7810d7bed3014d1c9541eb8b7b5
x86 50404124 2d90dc11ec4ad85f71636752951db4fa3444cc9553f4d29287d0fc0ee270e2ec
x86_64 46780192 e966097c20230e3e766fe0077aa5ce4b5e7373e49877a6bb6c87162aee8a98e6
"""
