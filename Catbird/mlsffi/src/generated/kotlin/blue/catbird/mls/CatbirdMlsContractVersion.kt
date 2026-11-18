// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ bc2762a004219fa562d5d9b9077f90a949931af9
// Source inputs SHA-256: 452843e23e388f08039e351eebb540e4cd6ed0ff4a1502a59e6228bf0d214195
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "bc2762a004219fa562d5d9b9077f90a949931af9"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "e65dead73bd1478d1f595ca9494f67df9894fbdd8e726decde067d15217126e9"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 34939536 a9ecbc9cb2faa07aa98de7e3e1a49a0095bfae6297ff2e01d9e843a6aa1cffe8
armeabi-v7a 25088956 aa9e2c848bee17fc04e2ea6244a5f57b099e1398c9ee6abe5bba7d6805499685
x86 38268196 3048dd14e79ef8ea39dcc48c13a8de21f1a15784a6c08082625cda78300ec8e2
x86_64 37072760 0722bef181b8987256f0e8430cab951444377303b3e2ddefa4225a4448454633
"""
