// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 5a39327b
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "5a39327b"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8b118c61cfaad8152ff1db5bc49771e4f4073fb0ad43a1e2eed5059f8edc126a"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 35795904 96178513af5751fe0dccd2223334d4d3d25bc434ea94c89a60d3c702f078d4ae
armeabi-v7a 26490908 f10d10825f33493117d6a4cac661d3c8c66c11aa57fe2655e7355baeca48b59d
x86 40302368 827031a89824d46e138fa4475243ce131a6577db81ebbaa800544b58f1d08500
x86_64 38157368 d37c625f25ddacf890c3f86a4177426ac35685229d007686a425dfbbc1a27bc2
"""
