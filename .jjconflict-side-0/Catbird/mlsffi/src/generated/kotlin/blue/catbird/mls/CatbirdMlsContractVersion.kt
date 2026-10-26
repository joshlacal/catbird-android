// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 1b34865afc30a69c9b7fc78784c433513b40b656
// Source inputs SHA-256: d76c6f000e2760d90c45494fbdb52e0f1aa0e7a040cdacde6eb7d3bf4f4071a5
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "1b34865afc30a69c9b7fc78784c433513b40b656"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "548b3721896700f2e98d9df64ebc341258536d7c97c25751f0345a05078421b3"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 47576216 a10d7e8e1ab1eadb0405de012c48d57e27431d498bc68809a5e027502d4fa12c
armeabi-v7a 35720868 369c572125a088e1f958b45672da6dee7367b17146c3ae8df7cbd834dc4ad902
x86 56207364 abd19cbd6e2fba651e6f0c244d31af7708672c8c1898217ba7b00525197ae7a9
x86_64 51436744 56fbb411bc5d8236cb586af2a3057e10b15a49c46e82e29f51363f3ca6a7c9bb
"""
