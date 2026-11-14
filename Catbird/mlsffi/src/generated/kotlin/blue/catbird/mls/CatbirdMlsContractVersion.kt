// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 6d9119b7082e644fff0d92846634fb788ed77298
// Source inputs SHA-256: 2af2dd496512a5c6f782315495481ab31c290e8210981034f79bc16307dbb50b
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "6d9119b7082e644fff0d92846634fb788ed77298"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "0aa81b036d0739b1d745b93ed9264fcb23047d159c903d6970eba7d48b01a4e6"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 33295944 da4e4f12f64a99c1e7eac54893a25477409d2f596af69c5f2ebbe5a79035ed40
armeabi-v7a 24069032 80dc39a4fa1798de1b3a807a3ab67ecf8790082639bc302fa279723eab81685a
x86 36590644 13d81a40246d678f81f8ededc46e4435fb8c462b45bc5a521f2f3ecb339e76f4
x86_64 35073608 be0b7c7cbc3643eff65a136efdbb09bc0497e869e0a0432217c5d46ad7e487fa
"""
