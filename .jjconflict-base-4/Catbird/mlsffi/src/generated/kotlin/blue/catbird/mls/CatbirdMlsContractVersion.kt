// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 5e92d63d
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "5e92d63d"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8a683f7f5beb2c59c7f377127c1bb615bde59a51eeeb1c8901b31d52318e33d2"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42879136 5f6f7239583a4830191a26f4dc31741abc0322f66a7ce1f1d165f5699aac456c
armeabi-v7a 32190856 36b8829cca0e47a357a3050eb3b9e91845864486f662745f2d287a3acce9f32f
x86 49522364 e22171efe1b9dd8e1a9355265f41dbee04740f387bb04be7f5d68deab0fa68c8
x86_64 46045376 9930bd521dd054cd45dc3cf0927ebad9c5ba25048f9b3688ddd4f157232222b1
"""
