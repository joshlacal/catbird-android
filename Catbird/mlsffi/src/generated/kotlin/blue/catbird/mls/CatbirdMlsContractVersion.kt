// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ b530edae9ddba1edcc01c72a5e89493735e13a74
// Source inputs SHA-256: e3921bf4987f3b189dbc83882aad4fe779d68e7b70c91aa366017255fe93313b
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "b530edae9ddba1edcc01c72a5e89493735e13a74"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "1c94704136d3671d8ff45b6826b9672059cf0601a33003a4e4347545b4e8edda"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 25834392 3e9a51884b040e6ced5a831039b47d0c24e3095f3f924fa90b74f144857567ee
armeabi-v7a 18749320 ee8a20d545e10950f4b28e2af4d917e30a62555567e47019eefea550b508b120
x86 32815728 2e56fa614e37e051295097aa18084302a4029d08f7d2d906b92566f86cb0cb1e
x86_64 31018832 bd47ec12aa5922495c3d3ddea814bf963837181ef81ee76529311a4a071a7046
"""
