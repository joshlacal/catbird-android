package blue.catbird.feature.chat.workspaces

import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.auth.gateway.GatewayScopeGrantMatching

/**
 * The account permissions workspaces and `#channels` need on top of encrypted chat.
 *
 * The strings match Nest's upgrade allowlist (`nest/catbird/src/models/oauth_upgrade.rs`) and the
 * iPhone app's `WorkspacePermissions` byte for byte. They stay out of
 * [MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES], so an account that never opens a workspace keeps
 * encrypted chat without being asked for more.
 */
internal object WorkspacePermissions {
    /** Permission set for taking part in Atmosphere Groups as the member, not as the group. */
    const val PARTICIPATE_SCOPE = "include:org.atgrp.authParticipate"

    /** Reads a group's workspace configuration. */
    const val WORKSPACE_READ_SCOPE = "space:blue.catbird.chat.workspace?action=read&authority=*&skey=self"

    /** Reads a group's channel list. */
    const val CHANNELS_READ_SCOPE = "space:blue.catbird.chat.channels?action=read&authority=*"

    private val encryptedChat = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.filterNot { it == "atproto" }.toSet()

    /** The encrypted chat mailbox with the `channelKeyring` collection added. */
    val CHANNEL_MAILBOX_SCOPE: String =
        withCollection("space:blue.catbird.partridge.mailbox?", added = "channelKeyring", before = "circleOwnerState")

    /** The conversation archive with the `eraLink` collection added. */
    val CHANNEL_CONVERSATION_SCOPE: String =
        withCollection("space:blue.catbird.partridge.conversation?", added = "eraLink", before = "mek")

    /** Everything a workspace needs, including the encrypted chat permissions it is built on. */
    val required: Set<String> =
        encryptedChat +
            setOf(
                PARTICIPATE_SCOPE,
                WORKSPACE_READ_SCOPE,
                CHANNELS_READ_SCOPE,
                CHANNEL_MAILBOX_SCOPE,
                CHANNEL_CONVERSATION_SCOPE,
            )

    /** The Space permissions `org.atgrp.authParticipate` stands for. */
    val participateSpaceScopes: Set<String> =
        setOf(
            "space:org.atgrp.meta?action=read&authority=*&skey=self",
            "space:org.atgrp.members?action=create&action=delete&action=read&action=update&authority=*" +
                "&collection=org.atgrp.confirmation&skey=self",
            "space:org.atgrp.inbox?action=read&manage=create&skey=self",
        )

    /** The service methods `org.atgrp.authParticipate` stands for, each for any audience. */
    val participateMethods: Set<String> =
        setOf(
            "org.atgrp.requestJoin",
            "org.atgrp.cancelJoinRequest",
            "org.atgrp.internal.getJoinRequest",
            "org.atgrp.leaveGroup",
            "org.atgrp.internal.getActorInvites",
            "org.atgrp.internal.declineInvite",
            "org.atgrp.mod.submitReport",
            "org.atgrp.mod.submitAppeal",
            "org.atgrp.mod.querySelfHistory",
        )

    /** The permissions in [required] that [granted] does not cover for [accountDid]. */
    fun missing(
        granted: Set<String>,
        accountDid: String,
    ): Set<String> =
        required.filterTo(LinkedHashSet()) { scope ->
            val covered =
                GatewayScopeGrantMatching.grants(granted, cover = scope, accountDid = accountDid) ||
                    (scope in encryptedChat && MlsSdkManager.scopeGranted(granted.toList(), scope, accountDid)) ||
                    (scope == PARTICIPATE_SCOPE && coversParticipation(granted, accountDid))
            !covered
        }

    /**
     * A server may report a permission set as the permissions inside it instead of the
     * `include:` string that was requested. Every part has to be present to count.
     */
    private fun coversParticipation(
        granted: Set<String>,
        accountDid: String,
    ): Boolean =
        granted.flatMapTo(HashSet(), ::methodsForAnyAudience).containsAll(participateMethods) &&
            GatewayScopeGrantMatching.grants(granted, coverAll = participateSpaceScopes, accountDid = accountDid)

    /**
     * Methods an `rpc:` scope allows for every audience: `rpc:<method>?aud=*` or
     * `rpc?aud=*&lxm=<method>&lxm=<method>`.
     */
    private fun methodsForAnyAudience(scope: String): Set<String> {
        val resource = scope.substringBefore('?')
        val parameters = scope.substringAfter('?', missingDelimiterValue = "").split('&')
        val isRpc = resource == "rpc" || resource.startsWith("rpc:")
        if (!isRpc || parameters.none { it == "aud=*" || it == "aud=%2A" }) return emptySet()
        val listed = parameters.filter { it.startsWith("lxm=") }.map { it.removePrefix("lxm=") }
        val named = resource.substringAfter(':', missingDelimiterValue = "")
        return (listed + named).filterTo(HashSet()) { it.isNotEmpty() }
    }

    private fun withCollection(
        family: String,
        added: String,
        before: String,
    ): String {
        val marker = "&collection=blue.catbird.partridge.$before"
        val base = encryptedChat.single { it.startsWith(family) }
        check(marker in base) { "Encrypted chat permission is missing $before" }
        return base.replace(marker, "&collection=blue.catbird.partridge.$added$marker")
    }
}
