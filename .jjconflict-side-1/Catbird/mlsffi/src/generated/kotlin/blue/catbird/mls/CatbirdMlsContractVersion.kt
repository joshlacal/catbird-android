// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: /Users/joshlacalamito/Developer/Catbird+Petrel/.codex-workspaces/task1-clean-chat-signed-request @ d69da1e1
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 1

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "d69da1e1"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "a456d4f0e1180ed5aa43f1122aced1608a68bea855334a1a3700cb76e30d5494"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 496288432 6a2c91863746573ac560f286e801b73de2806c690c7951a16594c1d8f152a3c3
armeabi-v7a 387855160 a3e77fc2d358be889a03d90cc71f5532a591e09692593f4e1137c168e28e3747
x86 383324784 753574130290b8447da57145beb52a6d55e39cbadf7ab890f8371fc9b8651975
x86_64 481123664 5de3dd56fd2035ce114c0031c947b8737cfebd19442dbfa625a54bb78009506c
"""
