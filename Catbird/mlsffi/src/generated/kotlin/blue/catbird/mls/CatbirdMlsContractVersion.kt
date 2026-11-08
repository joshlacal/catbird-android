// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 085e8a7435c2b1c61189040e626b680f7572559f
// Source inputs SHA-256: a45d3818361a64a53f4899e61c39fe039b829c91db7dfa28e199f08f73a47a65
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "085e8a7435c2b1c61189040e626b680f7572559f"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "c657e30806ae42f56840475ca315be4db46319c564b67e42fdfeff6bac147e1f"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 30257104 75ea651d8c13f4a4a9013a75d3a655954b730a911bb37289bb7393c797acb0db
armeabi-v7a 21547100 3c8b3868b3fc8346ef96160ffcf28468e03d1440bf40c0f3d9ce281cd2723b87
x86 32361744 eb69e671815a8b794860472bce4ffee66e138861cee442e91fcc33e122eba2c2
x86_64 31539880 099cea95f30ce27877de7fa6fd1a314ced00eebea5cf3f1a749078697bf46a02
"""
