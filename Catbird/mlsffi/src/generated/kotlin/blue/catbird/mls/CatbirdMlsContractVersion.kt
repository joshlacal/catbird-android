// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 1f68fb16f44d63285cf4bb4acd261ae5dae94f9e
// Source inputs SHA-256: c176920cb2c9f278172d16b39c73cf61249edf27cdf4392f4810eeb349a162a2
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "1f68fb16f44d63285cf4bb4acd261ae5dae94f9e"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "55d13d2697c093ea7212dc7ad9a8cada4109c1f6789bd09dea6b51d6ea60ca19"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 23063392 c505f23ca7171eaa1ed654af0a39aa75b1df11521b0d1245e08294ee21030e1e
armeabi-v7a 16081592 4ec4f1eec156ce4843db644e8482d136c945e119899d9adcd407abc959cb9e2a
x86 23466640 e46565d45eafee6ac11a9df0db543d23bf161574693c10a57e37aca97b1f8cd8
x86_64 23490176 83484f266ef60f7924c4ccf350074a2e9893d0ff3dc1f1a3443edac05674f541
"""
