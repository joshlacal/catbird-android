package blue.catbird.mls

/**
 * Translates internal MLS / Labyrinth / ATProto Spaces status and recovery metadata
 * into calm, plain-English copy for everyday users while keeping technical details
 * scoped strictly to explicit diagnostics views.
 */
object EncryptedChatCopy {
    /**
     * Stable fingerprint of an account's encrypted-chat eligibility status.
     * Used to persist banner dismissal until the underlying eligibility reason changes.
     */
    fun eligibilityFingerprint(status: SpacesEligibilityStatus): String {
        if (status.eligible) return "eligible"
        return when (val reason = status.reason) {
            is SpacesUnavailableReason.Available -> "eligible"
            is SpacesUnavailableReason.MissingOAuthScopes ->
                "missing_scopes:${reason.missingScopes.sorted().joinToString(",")}"
            is SpacesUnavailableReason.PdsDoesNotSupportSpaces -> {
                val msg = status.userMessage
                when {
                    msg.contains("could not be cleared", ignoreCase = true) -> "incomplete_wipe"
                    msg.contains("check your connection", ignoreCase = true) ||
                        msg.contains("retry", ignoreCase = true) -> "transient_check_failed"
                    else -> "server_unsupported"
                }
            }
        }
    }

    /** Plain-language summary suitable for default inbox banners and settings cards. */
    fun eligibilityHeadline(status: SpacesEligibilityStatus): String {
        if (status.eligible) return "Available"
        return when (status.reason) {
            is SpacesUnavailableReason.Available -> "Available"
            is SpacesUnavailableReason.MissingOAuthScopes -> "Grant permissions to finish setup"
            is SpacesUnavailableReason.PdsDoesNotSupportSpaces -> {
                val msg = status.userMessage
                when {
                    msg.contains("could not be cleared", ignoreCase = true) -> "Storage reset needed"
                    msg.contains("check your connection", ignoreCase = true) ||
                        msg.contains("retry", ignoreCase = true) -> "Couldn't check server support"
                    else -> "Not yet available on your server"
                }
            }
        }
    }

    /** Plain-language body copy with zero PDS URLs, lexicon names, or OAuth scope strings. */
    fun eligibilityMessage(status: SpacesEligibilityStatus): String {
        if (status.eligible) {
            return "Encrypted chat is available for your account."
        }
        val raw = status.userMessage
        if (raw.contains("could not be cleared", ignoreCase = true)) {
            return "Encrypted chat data from an earlier sign-out could not be cleared from this device, " +
                "so encrypted chat is unavailable for this account. Clearing the app's storage " +
                "removes it. Standard Bluesky DMs remain active."
        }
        return when (status.reason) {
            is SpacesUnavailableReason.Available ->
                "Encrypted chat is available for your account."
            is SpacesUnavailableReason.MissingOAuthScopes ->
                "Approve encrypted chat permissions for your account to finish setup. Standard Bluesky DMs remain active."
            is SpacesUnavailableReason.PdsDoesNotSupportSpaces -> {
                if (raw.contains("check your connection", ignoreCase = true) ||
                    raw.contains("retry", ignoreCase = true)
                ) {
                    "Could not verify whether your account server supports encrypted chat. Check your connection and retry. Standard Bluesky DMs remain active."
                } else {
                    "Encrypted chat is not yet available on your account server. Standard Bluesky DMs still work."
                }
            }
        }
    }

    /** Technical details reserved exclusively for the collapsed Advanced & Diagnostics section. */
    fun diagnosticSummary(
        status: SpacesEligibilityStatus,
        backupStatus: LabyrinthBackupStatus,
    ): String {
        val reasonDetail =
            when (val reason = status.reason) {
                is SpacesUnavailableReason.Available -> "server_support=available"
                is SpacesUnavailableReason.MissingOAuthScopes ->
                    "missing_permissions=${reason.missingScopes.size}"
                is SpacesUnavailableReason.PdsDoesNotSupportSpaces -> "server_support=unavailable"
            }
        val backupState = if (backupStatus.backupEnabled) "enabled" else "disabled"
        return "Backup: $backupState · Epoch ${backupStatus.epochSeq} · $reasonDetail"
    }

    /** Maps raw recovery mechanism tags into user-friendly labels. */
    fun recoveryMethodLabel(mechanism: String): String {
        val normalized = mechanism.trim().lowercase()
        return when {
            normalized == "code" || normalized.contains("recovery") -> "Recovery code"
            normalized.contains("passkey") || normalized.contains("prf") || normalized.contains("webauthn") ->
                "Passkey backup"
            normalized.isBlank() -> "Backup method"
            else -> normalized.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    /** Fallback label when a suspected quarantine DID cannot be matched to a known member. */
    const val QUARANTINE_UNRECOGNIZED_DEVICE_LABEL: String = "Unrecognized device"

    /** Plain-language explanation for the quarantine learn-more dialog. */
    fun quarantineLearnMoreIntro(): String =
        "Catbird detected that one or more devices in this conversation sent invalid messages. " +
            "To keep your chat safe, your device paused sending locally. " +
            "You can keep reading older messages."

    /** Plain-language recovery guidance for the quarantine learn-more dialog. */
    fun quarantineLearnMoreGuidance(): String =
        "Tap Reset conversation to start a fresh encrypted session with the current members. " +
            "Earlier messages stay readable, and new messages can flow again."

    /** Plain-language confirmation copy for the quarantine reset dialog. */
    fun quarantineResetConfirmBody(): String =
        "This starts a fresh encrypted session for everyone in this conversation. " +
            "Earlier messages stay readable, and you can send messages again once the reset finishes."

    /** Technical details reserved exclusively for the collapsed diagnostics row in the quarantine dialog. */
    fun quarantineDiagnosticsSummary(
        reasonTag: String,
        suspectedDids: List<String>,
    ): String {
        val normalizedReason = reasonTag.trim().ifBlank { "unknown" }
        val didsSummary =
            if (suspectedDids.isEmpty()) {
                "none"
            } else {
                suspectedDids.joinToString(", ")
            }
        return "reason=$normalizedReason\nsuspected_dids=$didsSummary"
    }
}
