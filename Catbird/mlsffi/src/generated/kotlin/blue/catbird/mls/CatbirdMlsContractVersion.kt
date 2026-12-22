// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ c1ad4fdecb96a7b7cc807538eb76a5f0504c6b24
// Source inputs SHA-256: a2c8b87d6a20acb83008455dfcdecdd16b061e0352858da8856cb2f8cd7614c5
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 2

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "c1ad4fdecb96a7b7cc807538eb76a5f0504c6b24"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "0c0b02ef6cdba3230ac2b02f5a2c7cb64c90ae4afbb9500682787fb80ca5c4be"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 50080376 d2f02112bc0cbf9eaa90cd9fd42a5a8d1fe91f0de0f209d0b66c1e6650842edb
armeabi-v7a 34762348 819b942902f3bfe18c9a15fb9a9041f3e01ffb90b0536cc8483499ff9a17ee87
x86 57432604 f374c989c30b4963277dc34a4a22d4fa0ac7facdffdccdfe118e9cbe2969446d
x86_64 52934952 491bbe37389d28b29bf894a646646a15d1bf193328ae360dacbc12eae8bfa438
"""
