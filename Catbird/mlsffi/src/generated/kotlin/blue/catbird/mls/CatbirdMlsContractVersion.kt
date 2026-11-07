// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 5b9898e898b44527d5d790a4aa696d6bf0965993
// Source inputs SHA-256: 7ae6070b7903b8fafcaf8e3032a5939dcf5dcad9cd969b1b2b5d5a93f63d0ddf
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "5b9898e898b44527d5d790a4aa696d6bf0965993"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "4d4aa89d7332612fdf4262adbab93c5e0728eeae5e642991786d927e1bf22dd3"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29888960 0a63a489146e0d3cd00100954e540d0a744295bf8898f597be6b2c0125086a70
armeabi-v7a 21296440 6a6403bc3754559fd8cefe9960da09057e892b376c41dba3176fa8a2922424ba
x86 31829828 a8e59764a921607b347e1c8877d2dec9307772ee66df45e3898d038b952c3ae2
x86_64 31236072 13effe0fcb52905bf2e59a1b496d5fe9fd20890aa94acdc1a8084000c5aaa9eb
"""
