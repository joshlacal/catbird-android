// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 0756d96ba1f9a70985a37a42681f888c1525e3eb
// Source inputs SHA-256: 723eee20997a6eca31e6fa7bb0cd8686764e8b37212fb2139c60feaf8db3a074
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "0756d96ba1f9a70985a37a42681f888c1525e3eb"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "548b3721896700f2e98d9df64ebc341258536d7c97c25751f0345a05078421b3"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 47478424 655c68d0e073b27f38b8d5ed4b28fddbda17a2acf5d1787f011e2a2dc8ac5acc
armeabi-v7a 35607056 ced5a172a989e90a622da0099d360d7008c3a85ec2ce3c14222fd88378b11116
x86 55907368 62671e4c0ad71a53441767a563b37219f465c629e3539026a0bf50ca7412a2bf
x86_64 51230768 2c21d5bfdd22fdc009f5d62c61c9fecdca9dd9a46a1f2bb3c07f20b4b46400e8
"""
