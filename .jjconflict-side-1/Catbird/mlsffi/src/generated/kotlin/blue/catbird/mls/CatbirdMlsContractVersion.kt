// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 48f8adcaa0c18cd211ba2545581fca4a8ec175b0
// Source inputs SHA-256: 2d36d90e332f6f25aa4fb21d606aaa071c5aa7d1ad5522f16096d2ea139e352e
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "48f8adcaa0c18cd211ba2545581fca4a8ec175b0"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "eac3129b81f9dde5fb4427935de112697f789fe48943fd57f6e0ec24b6d1d645"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 47627712 b2be57a52c055af81ed0d863d24f58efc81edfc8fb380bb9559de1bd82ea6fea
armeabi-v7a 35755868 bfa62597e396327a9f140af7aa7c0dbb76259c06d847726fd18266f87c9c848c
x86 56261816 f804027717371a19a02307bda38ac7dcd848e45ed1a738874b2e0fbc2fa981e9
x86_64 51515672 df52113c69dac51b32239e19ed2657cca9e0513227a28874e5e241c9598b5280
"""
