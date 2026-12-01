// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ ae1f1a1605912e0d4c8287aaac299f167ef0ee45
// Source inputs SHA-256: cbdf7b16641bea14ac8dc401ab2de637f30f52b69c11a0209d3a3b195a9cdbd2
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "ae1f1a1605912e0d4c8287aaac299f167ef0ee45"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "9b8b51c62507743caead6e2f87f911f08b0e69ed85f0d93405f199b90b2d5a79"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 31028720 84872024651e59d228cd70f40c57fda25ed765d3f43d52d5ca118c2413f4a45f
armeabi-v7a 22090408 cbb5ff83fb59b3e811b405aef16c4634e0ba161314c23f70c7ee58bd091dc28c
x86 34664300 be33a78d830ea9a5efd9233a6fd53dd91014b0ada7fb38b759cb0a22fec7285a
x86_64 32957776 9ebaab55e0abf830ecfaa5aceeec5385bf7b486e15b4c6a5f0bb997f9487fc99
"""
