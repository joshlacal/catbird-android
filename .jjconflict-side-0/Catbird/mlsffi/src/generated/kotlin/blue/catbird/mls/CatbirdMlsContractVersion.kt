// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ unknown
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "unknown"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "2bee5d421043ffce8dfaa179c3ed52416a6bfef7e4830030bb9469e439466fd2"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 38107584 4bef46b09b474e8645e4bfc913f86ab57e6ba320b4299f36a81b3adff30e9026
armeabi-v7a 28518096 1ad3d5a4b2b647b9ff893d61479b52b4f3ec221c9ccff819ea197b5e9dd92582
x86 44215412 67982091b64966506481a8095690b347d4f0897e58b78f13704826b90e1887d8
x86_64 41286160 b113de70fa78b6309e853ed0439917634819eb5b28c28cd891e6ce554329ad19
"""
