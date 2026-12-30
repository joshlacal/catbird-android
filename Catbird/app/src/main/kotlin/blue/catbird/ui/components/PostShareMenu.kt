package blue.catbird.ui.components

import androidx.compose.runtime.Composable
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.model.ShareSubject
import blue.catbird.services.interactions.PostShareService

/**
 * Compatibility wrapper around [EntityShareSheet] for standalone post-sharing surfaces
 * (such as [blue.catbird.feature.thread.ThreadScreen]'s fallback when [LocalPostActionController] is absent).
 */
@Composable
fun PostShareMenu(
    postUri: String,
    authorHandleOrDid: String,
    labels: List<String> = emptyList(),
    postShareService: PostShareService,
    sessionManager: SessionManager? = null,
    unifiedChatRepository: UnifiedChatRepository? = null,
    onDismiss: () -> Unit,
    onSendInChat: (conversationId: String, isMls: Boolean, url: String) -> Unit = { _, _, _ -> },
    onOpenChatPicker: (url: String) -> Unit = {},
    onShared: (() -> Unit)? = null,
) {
    EntityShareSheet(
        subject =
            ShareSubject.Post(
                uri = postUri,
                authorHandleOrDid = authorHandleOrDid,
                labels = labels,
            ),
        postShareService = postShareService,
        sessionManager = sessionManager,
        unifiedChatRepository = unifiedChatRepository,
        onDismiss = onDismiss,
        onSendInChat = onSendInChat,
        onOpenChatPicker = onOpenChatPicker,
        onShared = onShared,
    )
}
