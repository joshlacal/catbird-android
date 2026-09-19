// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4589e82e
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "4589e82e"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "dd9481a2b370dc2ccfda29fd01e6ac336481bc92f16539f315b4636a61c9b069"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 43006352 b714920e4365522cd7d8eecbd64a1eff10eed2e476d0398a7bd0c28b0618c405
armeabi-v7a 32248564 1174eafd9081275d772a42d15bda8ee24e88e7875dc6cfbad3d178744998d31e
x86 50105904 fe8b54766906d807e4680638bc0a1cb03614a3d3e35df5d48b657617830a4b1e
x86_64 46491544 54b07e224637d7ace24e7b63d8a35217b8c7b9f1f86ac6c3778ce68f826b1c10
"""
