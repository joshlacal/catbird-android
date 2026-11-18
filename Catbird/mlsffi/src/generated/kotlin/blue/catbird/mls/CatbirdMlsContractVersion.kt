// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 53d02fc296f7d5c20930802ed9f2d0363d8c5d8c
// Source inputs SHA-256: 64edc2f3591fb3339455f626db95cc0809215aafaeeed5d5807d5ea2cc6609a9
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "53d02fc296f7d5c20930802ed9f2d0363d8c5d8c"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "e65dead73bd1478d1f595ca9494f67df9894fbdd8e726decde067d15217126e9"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 34980400 790cd9a0fce503e2f8ce4fed1ee68ff1f55584c7189431015539fefeb62649d5
armeabi-v7a 25124872 0b73218f5e7c599ea95ec7e842eddad78816ede3ce406c7b393b27c6cc243709
x86 38316108 cf7ddc52298d0e956ec62fd42c277d809b1c09961037b374cc634419ea136783
x86_64 37017032 035bc118d0222fc38f1ee39d7254a423d84ec697856a7fb7976587c364dd6afe
"""
