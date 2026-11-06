// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ f609cd3413eff8dc291f25e607290627c16c4a0e
// Source inputs SHA-256: 76c245d1653583a221299d921f033463452f2b4c09e0c165395fe362b65a50c2
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "f609cd3413eff8dc291f25e607290627c16c4a0e"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "4d4aa89d7332612fdf4262adbab93c5e0728eeae5e642991786d927e1bf22dd3"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 29901328 690727599fe16d37a311e365dddf9929ddd2aeaac04957a2eeca468cbc1d24bf
armeabi-v7a 21239284 8f77f0d2be9c59baadff643fc872f13bb9b37c3f0198ccdb4e0efc85092170ef
x86 31855864 cc90721d44e0e130c3a31d9a602c834252b94ddf8a1ab25065cbcd64fc612452
x86_64 31168696 8fe6e2f756f02ca4ad82d8693c440fc91019579e979a11f66e5156e2d7656bae
"""
