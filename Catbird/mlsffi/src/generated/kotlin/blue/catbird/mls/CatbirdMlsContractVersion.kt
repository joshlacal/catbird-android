// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ c31fdb99e7d21df5cde3c93ad02e76cdcbe7bacd
// Source inputs SHA-256: 5484cacb53afc87d83cdfe2f5c5e5bbfcd7f3f826d36b05e983a011c98017a12
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "c31fdb99e7d21df5cde3c93ad02e76cdcbe7bacd"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "884cbde43921df39890a6fe2be9cd1db67074c20c2671d3163a0549a052c7bf0"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 47727808 c2bafcb01ff924d4b9b34a0d06929687e80102348260c50447a69ef42a70c379
armeabi-v7a 33146132 37c7868ba99749372c7e696e94c35e77e2f535f67de12314fa912a0f640ce8a9
x86 54526716 379034d5298bb58de0a7221611eccf4e1f9ba8c8ff932056c7d5978f05ba8486
x86_64 50363856 cb3a7a9939c2cb8098cb40a5d5fe8a0f59eb383ae2f50647a8f909002e6f25df
"""
