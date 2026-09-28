package blue.catbird.data.chat

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory draft store for conversation message input.
 * Preserves draft text per conversation ID across screen transitions within a session.
 */
@Singleton
class MessageDraftStore @Inject constructor() {

  private val drafts = ConcurrentHashMap<String, String>()

  fun get(convoId: String): String = drafts[convoId].orEmpty()

  fun set(convoId: String, draft: String) {
    if (draft.isBlank()) {
      drafts.remove(convoId)
    } else {
      drafts[convoId] = draft
    }
  }

  fun clear(convoId: String) {
    drafts.remove(convoId)
  }
}
