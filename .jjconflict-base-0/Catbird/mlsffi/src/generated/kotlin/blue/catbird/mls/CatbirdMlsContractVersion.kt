// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ ce53dc44
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "ce53dc44"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 42606512 bce70ed6e7e504f6124afe7f6eacf518900ed45150d0e51735ff7478f7554001
armeabi-v7a 31810456 fe65529d10252eeb71085a8dd2dc631f6cc01f586843d8390865b48c7cb5b76b
x86 49375144 dc6342d997fadc7a71492f41c865226316b4fdc230b5dda0ebd76c5dd82dc05e
x86_64 45835680 d2f2d182d11d5ab999e06416ac1234ce3c84871a8ace325e4c3efb11b42dd6d2
"""
