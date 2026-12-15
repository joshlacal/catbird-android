// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 5818029b9b5620ff3b82c16460df7cc51efeb697
// Source inputs SHA-256: 8fd4f3153fb65ba44e644b275e18a66a0c3b6669d3207dd120fee312df0fc541
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "5818029b9b5620ff3b82c16460df7cc51efeb697"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "6409db85fabd7f9b8702111a5966d2acd5e171b313b9c1e5402ec581701eef8f"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 49644248 5d1ec1688f30a556a25ab18d304b711bfa918bb9838f7ff2cc8bbc0491580e29
armeabi-v7a 34564948 10cfaa2cb07e009a9a0e81211056c4888f0ea16d1c7e1e1f46e6ea94caa64e3a
x86 57234304 732574c1ee789438890679a6aefff7f64bbe27403b288ca89c724d077ceac6c0
x86_64 52465880 7d1a2e9fa41e7836e2ec9d3c9443c0063539a275d3b68302a735f081fbb59b48
"""
