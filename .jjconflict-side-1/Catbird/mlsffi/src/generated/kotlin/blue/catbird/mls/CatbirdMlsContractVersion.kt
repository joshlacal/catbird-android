// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ f7fb3f1664dc68f11fd3e7afc469c178f3e19a1f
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
const val CATBIRD_MLS_SOURCE_REVISION: String = "f7fb3f1664dc68f11fd3e7afc469c178f3e19a1f"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "55d13d2697c093ea7212dc7ad9a8cada4109c1f6789bd09dea6b51d6ea60ca19"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 22752816 5f119059b623c43b28d9839111a0643719bad8600d0684f17692bd07b43fc373
armeabi-v7a 15841012 b97b6988c542dfd78cefbffcb6f3c47c251286d6d957d3ee899de411165ee21e
x86 23020456 4a6581ff2104242c11508bfb900ccc2d84125da63594af4bd7833f73c9274d94
x86_64 23167640 07ee15c1da04dfa2b3dfed16ed842f46f08c19b17c1decc4b44aaaaef1cabfb1
"""
