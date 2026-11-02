// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4855633939e73a6b1cd9aa1ef33b4344409d8995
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
const val CATBIRD_MLS_SOURCE_REVISION: String = "4855633939e73a6b1cd9aa1ef33b4344409d8995"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "94624cafb0aa34be7cb9805f5b57d560e7985dfc6c1deeb336910a68373a4861"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 25521760 0c47f68326c08f128e7d20e89359d082ab06ea27a048d3d58608bb02ad3ad556
armeabi-v7a 18067980 80b87f93bb1b987fe274699ed4236d8d5ad8b49d7d392f44cff51d051049ee3f
x86 26694400 9bfffd4706d2d48ee2af7f352597ed4cc33fb0676e4d6cfa2ed69445f216f3e6
x86_64 26432112 d3032a61a8c40d3a0b2d70dc0a9be56b18f6711bf0376f5d7798451d92e16044
"""
