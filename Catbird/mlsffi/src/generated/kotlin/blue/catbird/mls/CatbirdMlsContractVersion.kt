// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 0f4f6ff7f7e6827f0fb45fa7f723a773a1bba3eb
// Source inputs SHA-256: bc0de8029f7901f130039e2bfc74b9a0e3c04092dfecc1fecf305d94dddb7b1d
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "0f4f6ff7f7e6827f0fb45fa7f723a773a1bba3eb"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "0aa81b036d0739b1d745b93ed9264fcb23047d159c903d6970eba7d48b01a4e6"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 33901480 1f86e5beddbbf1b090e8b623218342f91fa3427e7261ea333d2617527d8af124
armeabi-v7a 24250224 28bd0858c660639d3f987e08ef1296d37cac05dc13f80fca8edad8dcf2dee2d9
x86 36886268 f9316fabffb1d331d56086d3ff7f413a0deaec62844ab7d12c5b6cb67a890847
x86_64 35726328 1797b00d9dd69c56759dd64c48d355637e41624a33dd80cefbc7d90463740cb3
"""
