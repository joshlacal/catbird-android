// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: /Users/joshlacalamito/Developer/Catbird+Petrel/catbird-mls-ffi-c7ed @ c7edab04
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 1

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "c7edab04"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "9557e1a209de12793a19646cf4943a1919ef04cf5d7077334ff3fb405a2decdb"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 496354776 40058c0dc73eb37824cb7ed66f68de10668f107dd3d6a30720b65ff34106f905
armeabi-v7a 386734620 2c41e20766e8d2d744514cdac23c678c427dccd060806dd97e0c9d47fc129a11
x86 381437752 996ce42a021f42a68a24930a1e9f7a84dcf056368a89dcc9895a955f80b92407
x86_64 481695384 ccee5436640f9654bd8bdb7a3405cad9de51d80211217dbd996acf06690cd8e4
"""
