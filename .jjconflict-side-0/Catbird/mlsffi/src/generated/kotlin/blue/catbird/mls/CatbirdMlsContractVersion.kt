// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 85d25801a538d82c85d11213d4aafaef213afa58
// Source inputs SHA-256: 3987d62347a651ef8d7863a20e00c5317113f4118385bca728431aa1510c100c
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "85d25801a538d82c85d11213d4aafaef213afa58"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "c657e30806ae42f56840475ca315be4db46319c564b67e42fdfeff6bac147e1f"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 30213976 ff8507d82c83f0873a23044b4cb8ebf34593d44d0683e902eab9e49daeeb6ecc
armeabi-v7a 21523020 76eb477bb5ea77443792b47679fcc131d565bd400ded3d7daf54568a9ee6bf44
x86 32313900 d878e9352d5939de134252aec337bd3a0e3d44aa5f55b6355ebb1f83f5bb3129
x86_64 31505888 5880310ca7f3654bb426ee1fc4d997b07bf754d75f8c9f6945a79c477c2e2d6e
"""
