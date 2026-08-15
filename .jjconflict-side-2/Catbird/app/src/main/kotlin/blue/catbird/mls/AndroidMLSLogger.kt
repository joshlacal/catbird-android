package blue.catbird.mls

import timber.log.Timber

/**
 * Routes log messages emitted by the Rust catbird-mls crate (via `info_log!`,
 * `warn_log!`, `error_log!`, `debug_log!` macros in `catbird-mls/src/logging.rs`)
 * to Android's logcat via Timber.
 *
 * Install by calling `MlsContext.setLogger(AndroidMLSLogger())` once the MLS
 * context is constructed — see MLSClient.ensureContext.
 *
 * Note: Rust `tracing::info!`/etc. macros are a SEPARATE channel and currently
 * not routed anywhere on Android. Only calls that use the `info_log!` family
 * of macros surface here.
 */
class AndroidMLSLogger : MlsLogger {
    override suspend fun log(level: String, message: String) {
        when (level) {
            "error" -> Timber.tag(TAG).e(message)
            "warning" -> Timber.tag(TAG).w(message)
            "info" -> Timber.tag(TAG).i(message)
            "debug" -> Timber.tag(TAG).d(message)
            else -> Timber.tag(TAG).i("[$level] $message")
        }
    }

    private companion object {
        const val TAG = "MLSRust"
    }
}
