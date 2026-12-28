// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ d42e937b35fc5611e6ac3e2cd7d9f70c7f0b0db6
// Source inputs SHA-256: 9ff81ea2dd7cd2183d49536ea7463fada2f62e2322ebe574c228debb5b770000
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "d42e937b35fc5611e6ac3e2cd7d9f70c7f0b0db6"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "e7b9dd1e817432ef8d1500da3e8c4fd9c95acf16f67159d37289b181527acbf7"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 24359320 23282b6abe019397814bdd6f62d5685225fbdac65f9ae1114509519bd004e91e
armeabi-v7a 17826568 642257d53b72e5b3c566c7fe209d2166be5261f5006dec17abaf64a85e01301f
x86 30808176 3510ef3d06fa6503e6384e60cb8268c4252a036beef01a9f8b20830a5dd10346
x86_64 29209040 a6123ce06fdac31ff17fe0135ea633d2bec2a2662092dfdf036af92088b227bd
"""
