// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 85c194653c967a16f93fcf1c5f29cf0c41aa9e60
// Source inputs SHA-256: e857ea66cf25ff2b6a13196492b0e8b95a42597c05265c1eb87fca32e1c7fbaa
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "85c194653c967a16f93fcf1c5f29cf0c41aa9e60"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "7df22a3ee37414a9822491a2fbe24f16c9bccdaed3bc27e3ca2fa021fb3bbacf"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 46885424 75ffe9fbd88bc7551d8ad1259c7bc6d54ea65f4eeba90a0adb7f231b978e6925
armeabi-v7a 32620192 68fbd3f1bd7a6d17562f2c1fc69c37e010a99ecd709a54503cee2ad80bc34cc4
x86 53671616 bdf4707d228b8a50f1d88451e567ea090a69850a0a026c8e0183946a0b994454
x86_64 49651816 11e952d3e326cf034c5f2cd072fb45d232f40141e7e944f81e73501ac6bcc796
"""
