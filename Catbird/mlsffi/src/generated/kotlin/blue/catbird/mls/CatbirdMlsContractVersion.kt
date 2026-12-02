// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ a050ef1002a30f693add0923ccbe0398ac7380e8
// Source inputs SHA-256: 8f6c347536eec0838f534e9485511fff674f69ae31cecf5371e505e57ad587d9
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "a050ef1002a30f693add0923ccbe0398ac7380e8"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "b42a100471aa5853ff2438bd4f3d49c42f163dcdba9b754483d15e54f7739d15"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 40853984 88f7f0299ce0c5cad6b52a90390f9289ee012a791239bf140e91014732250014
armeabi-v7a 28729428 815004b8d9f0cda4542579b507ac90da9e6b60e738bcdb851a248bcacbb1eaf9
x86 46787100 f776fe7699bd569bcb3ed31ff4904c700942608dcf3219b9cb9dfbb3d4d67a25
x86_64 43637504 4ea0674bf7d13917066289b3b90665352177c6b71130c15783dd4d311aa2e703
"""
