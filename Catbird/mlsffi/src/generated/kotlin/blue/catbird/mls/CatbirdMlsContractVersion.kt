// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 1e20815ea71e93a08d5787083e06a941cb63af9c
// Source inputs SHA-256: 65e7bd6fa44eed92f1c575d31b9fd8f4adbe2cdeddf94281c79086e1b13a7fd6
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "1e20815ea71e93a08d5787083e06a941cb63af9c"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "6409db85fabd7f9b8702111a5966d2acd5e171b313b9c1e5402ec581701eef8f"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 49083784 d0f9f7cef18660f3a40160fe92300263f544c4d9ac7c2e8de117d21d19936cf9
armeabi-v7a 34088948 f52c848a63483f2faffae7a8e1ebd6c6f29168b5d15a4c3ea4d8185bb190cec0
x86 56448040 748b39a772222ac18d1b984b1592dca4ec4d6440513391a9e6b88f18303879e7
x86_64 51900824 8d365f1a1de2c042a52ed031532b7b61ed0c49b6e47c44b0a1f0f4986ea54b63
"""
