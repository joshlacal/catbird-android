// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4164c4bf
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "4164c4bf"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "5d0fb553352f4e3c9a432d4f960fdcfe0acb296a7ef395e91e69e40444876e7b"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 555808448 499a6b379cbbea95350e213c1e9a6279c4da2ae8f14e7464f112b0cdba221c64
armeabi-v7a 429126056 23bf44429bc47073b969b640ee50c1cc523211bdb64ff1978c2428208a235db0
x86 427614164 c82a1d48fd88738b4b4a4f0d2990688a4a5dbe6c5326812aa7fdbafc8357bea5
x86_64 541928584 02f89cc8cb3515211143424adc9013ed5bc46df0a9f4ce72152ec829f47929a7
"""
