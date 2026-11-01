// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 63ccd1e184c49090e29775e6d6e5be52aae5c364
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
const val CATBIRD_MLS_SOURCE_REVISION: String = "63ccd1e184c49090e29775e6d6e5be52aae5c364"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "7d07dfb328a5bd199d86136873e4a5e7ed85637636941632e94193004b8953cf"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 21950672 2a4fb1595c0b8ecd9f5ceac1ca40c0075a0077eec2c3002c86fdb8b94c07626c
armeabi-v7a 15302224 5d0f72bab3ad4435351f6bbe53970e78d23870af281adc889114c4d66cd5d6f1
x86 22227052 7efa83d979773235c6432b1931b7d33f9b7eecb8dbc61898432aeacca366d030
x86_64 22277184 531a7f2238b984dd9f874f8c9a29ad00dbd78d3bb24a3d02afca2c3c930a9444
"""
