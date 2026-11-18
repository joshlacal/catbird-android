// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ c38a604b77e45963da8e539af1ea4c7f68530f41
// Source inputs SHA-256: 131f92bb666a41891b67738f706bb6b5614adb50ca326a3cab4bc7a44b81f079
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "c38a604b77e45963da8e539af1ea4c7f68530f41"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "c0cbaf182e47106d578954ccd2b546c1c3f6419e1c837c0aef4f8abc51a84a4e"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 34664640 77d9a58dfecb7cde9ccf6452a9be46301176cc6f05bbccd5f2ba2a49dd1ffdd9
armeabi-v7a 25055120 5f562d74fb91c8431369991c7856d410d1151ff633379b89eaea3c04abd9daf7
x86 38256208 3450b99a05f345b45b13873ca8ef80c739a49c61d6f49343d6b90f191c7312a5
x86_64 36698560 ec43c00e71ab7198dc6f7a5ec876bb3e281e3e13417bf0828e0f4be48f5baf20
"""
