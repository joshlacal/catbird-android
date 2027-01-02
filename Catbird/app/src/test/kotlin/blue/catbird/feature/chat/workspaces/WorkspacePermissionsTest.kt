package blue.catbird.feature.chat.workspaces

import blue.catbird.mls.MlsSdkManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePermissionsTest {
    private val did = "did:plc:alice0000000000000000001"
    private val encryptedChat = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.toSet()

    /** Copied from the allowlist in `nest/catbird/src/models/oauth_upgrade.rs`, which compares exact strings. */
    private val gatewayScopes =
        setOf(
            "include:org.atgrp.authParticipate",
            "space:blue.catbird.chat.workspace?action=read&authority=*&skey=self",
            "space:blue.catbird.chat.channels?action=read&authority=*",
            "space:blue.catbird.partridge.mailbox?action=create&action=delete&action=read&action=update" +
                "&collection=blue.catbird.partridge.attachmentManifest" +
                "&collection=blue.catbird.partridge.channelKeyring" +
                "&collection=blue.catbird.partridge.circleOwnerState&collection=blue.catbird.partridge.device" +
                "&collection=blue.catbird.partridge.epoch&collection=blue.catbird.partridge.epochMember" +
                "&collection=blue.catbird.partridge.inviteLinkSecret" +
                "&collection=blue.catbird.partridge.otcSession&collection=blue.catbird.partridge.ownerBatch" +
                "&collection=blue.catbird.partridge.readState&collection=blue.catbird.partridge.virtualDevice" +
                "&manage=create&manage=delete",
            "space:blue.catbird.partridge.conversation?action=create&action=delete&action=read&action=update" +
                "&authority=*&collection=blue.catbird.partridge.attachmentManifest" +
                "&collection=blue.catbird.partridge.authorRedaction&collection=blue.catbird.partridge.batch" +
                "&collection=blue.catbird.partridge.eraLink&collection=blue.catbird.partridge.mek",
        )

    @Test
    fun `asks for exactly what the gateway accepts`() {
        assertEquals(encryptedChat - "atproto" + gatewayScopes, WorkspacePermissions.required)
        assertTrue("The gateway accepts at most 16 scopes", WorkspacePermissions.required.size <= 16)
    }

    @Test
    fun `an encrypted chat session is missing only the workspace permissions`() {
        assertEquals(gatewayScopes, WorkspacePermissions.missing(encryptedChat, did))
        assertTrue(WorkspacePermissions.missing(WorkspacePermissions.required, did).isEmpty())
    }

    @Test
    fun `the wider channel permissions cover the encrypted chat ones they replace`() {
        val granted =
            WorkspacePermissions.required.filterNot { scope ->
                scope.startsWith("space:blue.catbird.partridge.") && scope in encryptedChat
            }
        assertTrue(WorkspacePermissions.missing(granted.toSet(), did).isEmpty())
    }

    @Test
    fun `an expanded permission set counts only when every part is present`() {
        val base = WorkspacePermissions.required - WorkspacePermissions.PARTICIPATE_SCOPE
        val spaces = WorkspacePermissions.participateSpaceScopes
        val methods = WorkspacePermissions.participateMethods
        val combined = "rpc?aud=*&" + methods.joinToString("&") { "lxm=$it" }
        val participate = setOf(WorkspacePermissions.PARTICIPATE_SCOPE)

        assertTrue(WorkspacePermissions.missing(base + spaces + combined, did).isEmpty())
        assertTrue(WorkspacePermissions.missing(base + spaces + methods.map { "rpc:$it?aud=*" }, did).isEmpty())
        assertEquals(participate, WorkspacePermissions.missing(base + spaces + "rpc:${methods.first()}?aud=*", did))
        assertEquals(participate, WorkspacePermissions.missing(base + spaces + combined.replace("aud=*", "aud=did:web:x"), did))
        assertEquals(participate, WorkspacePermissions.missing(base + combined, did))
    }
}
