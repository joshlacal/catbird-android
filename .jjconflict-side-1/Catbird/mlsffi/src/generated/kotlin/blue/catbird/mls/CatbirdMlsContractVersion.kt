// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 4c58fa72c175dacc4b424af92ba211e11462b0eb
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
const val CATBIRD_MLS_SOURCE_REVISION: String = "4c58fa72c175dacc4b424af92ba211e11462b0eb"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "94624cafb0aa34be7cb9805f5b57d560e7985dfc6c1deeb336910a68373a4861"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 25296688 86b6225ffd43e7684817c211ab7aac39a7b8f7591013770c6cf9dc02abbbeebc
armeabi-v7a 17940288 8b3a5aebe0fe2118e8a814c38e812b8b0292f3027c0f513757098020cda137c1
x86 26409900 a1a499d34f073b57730acbf4181ec8ec6a16caec0272d2e1df4e43c33ce13e5a
x86_64 26148504 b1e41ee9075ecda0022b0adfa1c7346a035e4db5108a8a2686203a55ae39ae5a
"""
