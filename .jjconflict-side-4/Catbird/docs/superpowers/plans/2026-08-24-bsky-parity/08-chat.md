# 08 — Chat (chat.bsky.convo parity)

Area: Bluesky DMs (`chat.bsky.convo.*` / `chat.bsky.actor.*`) parity for Catbird Android.
Parity target: `social-app` (`src/screens/Messages/*`, `src/state/messages/*`, `src/state/queries/messages/*`, `src/components/dms/*`).
Hard constraint: **MLS chat and the unified inbox are Catbird-native and must be preserved.** Every task below extends the Bluesky-DM half of the unified chat stack; nothing replaces `feature/chat/` MLS screens, `MLSSyncEngine`, or `UnifiedChatRepository`'s MLS flow. `chat.bsky.group.*` (Catbird gateway extension, present in both the social-app fork and petrel-kotlin) is **out of scope** for parity work, but unions that carry group variants (`listConvoRequests.requests`, `getLog.logs`, `messageView.embed` joinLink) must be handled without crashing.

---

## Part 1 — Feature Spec

### 1.1 Conversation list (accepted chats)

**Behavior** (`social-app/src/screens/Messages/ChatList.tsx`, `src/state/queries/messages/list-conversations.tsx`):
- Infinite query over `chat.bsky.convo.listConvos` (page size 10 in social-app), keyed by filters: `status` (`accepted`/`request`/all), `readState` (`all`/`unread`), `kind`, `lockStatus`. The accepted list passes `status: 'accepted'`; requests never appear in it.
- List refreshes on screen focus and on **every getLog batch** (throttled 500 ms leading+trailing); pull-to-refresh refetches both accepted list and requests list.
- Each row (`ChatListItem.tsx`) shows: other-member avatar + display name/handle, last message preview (deleted message renders "Message deleted"; own last message prefixed "You: "; message with only an embed renders "[embedded post]"-style preview), relative timestamp, unread dot/count (hidden when muted → shown dimmed), muted icon. Long-press/overflow menu: Mark as read (calls `updateRead` without messageId), Mute/Unmute, Go to profile, Block, Report, Leave chat.
- Empty state: "No messages yet" + Start conversation button opening the new-chat dialog. Error state: retry button re-fetching.
- A requests entry banner (`InboxRequests`) sits above the list showing up to 3 requester avatars + "N chat requests" and navigates to the inbox; hidden when there are no requests.
- Log events mutate the list cache in place: `logCreateMessage` bumps a convo to top and sets `lastMessage`/`unreadCount` (unless the convo is currently open — the `currentConvoId` provider suppresses the unread increment), `logReadConvo` zeroes unread, `logDeleteMessage` swaps preview to the deleted view, `logAcceptConvo` moves a convo from request→accepted caches, `logLeaveConvo` removes it, `logMuteConvo`/`logUnmuteConvo` flip `muted`.

**Acceptance criteria**
- Convo list paginates to exhaustion (not first page only); ordering is server order (most recent first).
- New incoming message re-orders list within one poll interval (≤ 60 s idle, ≤ 4 s while a convo screen is active) without a manual refresh.
- Mark-as-read from the row menu zeroes the badge immediately (optimistic) and survives rotation.
- Muted convos never contribute to the tab badge (server already excludes them from `getUnreadCounts`; client must not re-add).

**Endpoints**: `chat.bsky.convo.listConvos`, `chat.bsky.convo.updateRead`, `chat.bsky.convo.muteConvo`, `chat.bsky.convo.unmuteConvo`, `chat.bsky.convo.leaveConvo`, `chat.bsky.convo.getLog`.

### 1.2 getLog event bus (replaces blind polling)

**Behavior** (`social-app/src/state/messages/events/agent.ts`, `events/const.ts`):
- One process-wide bus per session. `init()` seeds the cursor by calling `getLog` with no cursor and keeping the **latest** `rev` (lexicographic max) as `latestRev`; it does not process that first batch.
- Poll loop calls `chat.bsky.convo.getLog {cursor: latestRev}`, pages until exhausted per tick, advances `latestRev` only monotonically (`ev.rev > latestRev`), and emits the batch to subscribers as one `logs` event.
- Poll cadence is the **minimum requested interval**: default 60 s; a foregrounded message screen requests 4 s (`ACTIVE_POLL_INTERVAL`); message-list screens request 30 s; app background = 5 min; suspended (logged out) = stopped. Requests are ref-counted handles that restore the default on release.
- Subscribers can filter by `convoId` (only log entries whose `convoId` matches are delivered).
- Error handling: network failures put the bus in Error state and emit `error`; recovery re-runs `init()` when there is no cursor, else resumes polling from the existing cursor (never re-seeds, so no events are skipped). Consumers surface a "connection lost — retry" affordance.
- On session client swap (token refresh / account switch) the bus keeps cursor and subscribers, only swapping the client.

**Acceptance criteria**: at 4 s cadence an open conversation receives messages/reactions/deletes from the other side without refetching `getMessages`; cursor never regresses; a failed poll never loses events (resume from last good `rev`).

**Endpoints**: `chat.bsky.convo.getLog` (params: `cursor`; output union `ChatBskyConvoGetLogOutputLogsUnion` — Android must at minimum act on `LogCreateMessage`, `LogDeleteMessage`, `LogAddReaction`, `LogRemoveReaction`, `LogReadConvo`, `LogAcceptConvo`, `LogLeaveConvo`, `LogMuteConvo`, `LogUnmuteConvo`, `LogBeginConvo`, `LogReadMessage`; group-only variants are ignored gracefully).

### 1.3 Conversation screen — session state machine

**Behavior** (`social-app/src/state/messages/convo/agent.ts`, `convo/types.ts`, `screens/Messages/Conversation.tsx`):
- Per-convo state machine with statuses `Uninitialized → Initializing → Ready`, plus `Backgrounded`, `Suspended`, `Error`, `Disabled`. Init fetches `getConvo` (or uses placeholder data pre-cached from list row tap) and first `getMessages` page (50/page), wires a convoId-filtered event-bus subscription, and requests the 4 s poll interval while focused.
- Message store is three ordered maps merged for render: `pastMessages` (history), `newMessages` (log/send results), `pendingMessages` (optimistic, client-ordered), plus a `deletedMessages` tombstone set. Log ingestion rules:
  - `logCreateMessage`: if id already in `pastMessages` (history fetch raced the log) update in place; else replace any same-id entry in `newMessages` (send raced the log) and (re-)insert in log order.
  - `logDeleteMessage`: remove from both maps, add id to `deletedMessages` so any message whose `replyTo` quotes it renders a "deleted" tombstone (`tombstoneDeletedReplyTo`).
  - `logAddReaction`/`logRemoveReaction`: replace the carried `messageView` wholesale if present in either map.
- Sending: messages append to a pending queue processed **sequentially** (one in-flight `sendMessage` at a time, preserving order). On success the temp entry is dropped and the server view inserted into `newMessages` by real id. On failure: HTTP status ∈ {1, 408, 425, 429, 500, 502, 503, 504, 522, 524} ⇒ `recoverable` (banner "failed to send — retry", queue paused, retry resumes whole queue; also auto-retried when the event bus reconnects); anything else ⇒ `unrecoverable` (failed items shown with no retry, must be deleted/re-typed). Empty text with no embed is silently ignored.
- Pending items render as `pending-message` with fake rev, current timestamp, optimistic embed/replyTo views; failed state greys them.
- History pagination: backwards from `oldestRev`; errors surface as an inline `HistoryFailed` item with retry; a firehose error surfaces as `FirehoseFailed` item with retry.
- Delete-for-self: optimistic tombstone add → `deleteMessageForSelf` with 2 network retries → rollback on failure.
- Focus lifecycle: on focus → `resume()` + `markAsRead(convoId)`; on blur → `background()` + `markAsRead(convoId)` again (read receipt on both enter and leave). Backgrounded > 5 min ⇒ full refresh on resume.
- Disabled state: `getConvo` failing with the account's chats disabled (mod action) renders the `ChatDisabled` screen with an appeal composer (ozone appeal report). App-password sessions without chat permission surface a distinct inline error.
- Blocked footer (`MessagesListBlockedFooter.tsx`): when viewer blocks or is blocked by the other member the composer is replaced with "You can read chat history but can't send new messages." + Unblock (only for own block; block-list blocks open a "blocked by list" dialog) + Leave chat.
- Request footer: `convo.status == "request"` replaces the composer area with Accept / Reject (`RequestButtons.tsx`, see 1.6); sending any message implicitly accepts (client optimistically flips status to `accepted`).

**Acceptance criteria**: two devices in the same convo converge (create/delete/react) within one active poll tick; message order is stable across race of send-response vs. log event; offline send shows retry banner and drains in order on reconnect; read receipt fires on open and on leave.

**Endpoints**: `chat.bsky.convo.getConvo`, `getMessages`, `sendMessage`, `deleteMessageForSelf`, `updateRead`, `getLog`.

### 1.4 Reactions

**Behavior** (`agent.ts` addReaction/removeReaction, `components/dms/EmojiReactionPicker.tsx`, `ReactionsDialog.tsx`, `MessageItem.tsx`):
- Long-press a message opens an action sheet with a quick-reaction row (5 default emoji + "+" opening a full emoji picker) above Reply / Copy / Delete for me / Report actions.
- `addReaction(messageId, value)` where value is **one emoji grapheme**; optimistic append with own DID + now timestamp; skipped if identical reaction already present; **max 5 reactions per message per user** (client throws before calling); rollback on error. `removeReaction` optimistic-removes own reaction and rolls back on error. Tapping an existing chip you already reacted with removes; otherwise adds.
- Reactions render as chips under the bubble grouped by value with count, own-reaction highlighted. Tapping-and-holding the chip row opens a reactions detail sheet listing each reaction with sender avatar/name (from `reactions[].sender.did` resolved against convo members).
- `messageView.reactions` is ordered ascending by creation time; log events deliver the updated message wholesale (no client merge math needed beyond replacement).

**Acceptance criteria**: reaction round-trips optimistically <100 ms perceived; 6th distinct own-reaction is blocked client-side with a toast; other-party reactions appear via getLog without refetch.

**Endpoints**: `chat.bsky.convo.addReaction`, `chat.bsky.convo.removeReaction` (both return the updated `messageView`).

### 1.5 Read receipts, unread counts, badge

**Behavior** (`state/queries/messages/conversation.ts` useMarkAsReadMutation, `get-unread-counts.ts`, `update-all-read.ts`):
- `getUnreadCounts` returns `unreadAcceptedConvos` and `unreadRequestConvos`, each **sentinel-capped at 100** ("more than 99"). Drives the Messages tab badge (accepted) and the Inbox entry badge (requests). Refreshed (throttled 500 ms) on every log batch; 15 s stale time.
- `updateRead {convoId, messageId?}` marks read; optimistic: zero the convo's unreadCount in all list caches and decrement the matching badge counter **unless at the cap** (capped value is not exact so never decremented). Rollback on error.
- `updateAllRead {status}` from the inbox ("Mark all read") zeroes every request convo optimistically.

**Acceptance criteria**: nav badge shows "99+" at cap; opening a convo clears its contribution immediately; badge survives process death (re-fetched on start).

**Endpoints**: `chat.bsky.convo.getUnreadCounts` (param `includeGroupChats`), `updateRead`, `updateAllRead`.

### 1.6 Chat requests inbox + accept/reject/block/report

**Behavior** (`screens/Messages/Inbox.tsx`, `components/IncomingRequestListItem.tsx`, `components/RequestButtons.tsx`, `state/queries/messages/list-conversation-requests.tsx`, `accept-conversation.ts`, `leave-conversation.ts`):
- Inbox screen lists `chat.bsky.convo.listConvoRequests` (union rows: `convoView` incoming requests; `joinRequestConvoView` is the Catbird group extension — Android renders unknown variants as nothing). Row shows requester profile, message preview, timestamp, and inline **Accept** / **Reject** buttons; tapping the row opens the conversation (message screen shows the same buttons in the footer while `status == "request"`).
- Accept: `acceptConvo {convoId}`; optimistic: remove from request caches, insert at top of accepted caches with `status: "accepted"`; rollback all caches on error. On success from the message screen the footer swaps to the composer.
- Reject is a menu: **Delete for me** (= `leaveConvo`, with toast), **Block account** (app.bsky.graph block via profile block queue, then leave), **Report** (opens report dialog on the request's `getConvoReportSubject`, then an after-report dialog offering block + delete). Rejecting from inside the convo pops back first.
- Mark-all-read button when any request is unread. Empty state: "Inbox zero!" style empty message. Requests are also invalidated by log batches.
- Message-screen for a request additionally hides reactions and shows sender profile header context (who follows whom).

**Acceptance criteria**: accepting moves the convo across lists optimistically and it stays there after refetch; rejecting removes it everywhere; blocked requester's convo never reappears; request badge decrements.

**Endpoints**: `chat.bsky.convo.listConvoRequests`, `acceptConvo`, `leaveConvo`, `updateAllRead {status:"request"}`, `app.bsky.graph.block` record CRUD, `com.atproto.moderation.createReport`.

### 1.7 Starting a chat: new-chat dialog, profile Message button, availability

**Behavior** (`components/dms/dialogs/NewChatDialog.tsx`, `ShareViaChatDialog.tsx`, `MessageProfileButton.tsx`, `components/dms/util.ts` canBeMessaged, `get-convo-for-members.ts`, `get-convo-availability.ts`):
- New chat: searchable people list (typeahead + follows as default suggestions); each row disabled with "Can't be messaged" when `canBeMessaged(profile)` is false: `associated.chat.allowIncoming` = `none` ⇒ false, `all` ⇒ true, `following`/unset ⇒ `viewer.followedBy == true`.
- Selecting a person calls `getConvoForMembers {members:[did]}` (creates or returns existing convo), pre-caches the convo, and navigates to the message screen. Errors: `recipient has disabled incoming messages` toast; `recipient requires incoming messages to come from someone they follow` toast.
- Profile screen Message button: shown when a DM is possible; uses `getConvoAvailability {members:[did]}` (`canChat` + optional existing `convo`) to decide between navigating directly (existing convo) and gating (cannot chat ⇒ button hidden/disabled). Availability is cached indefinitely per DID.
- Share-post-to-DM: the share sheet's "Send via direct message" opens the same people list; choosing a recipient opens the convo with the post URL staged as an embed (see 1.8).

**Acceptance criteria**: user can start a Bluesky DM from (a) chat list FAB/new-chat, (b) a profile, (c) post share sheet; a `none`-declaration recipient is not selectable; an existing convo is reused, never duplicated.

**Endpoints**: `chat.bsky.convo.getConvoForMembers`, `getConvoAvailability`, `app.bsky.actor.searchActorsTypeahead`, `app.bsky.graph.getFollows`.

### 1.8 Post embeds in DMs

**Behavior** (`screens/Messages/components/MessageInputEmbed.tsx`, `MessageComposer.tsx`, `components/dms/MessageItemEmbed.tsx`):
- Composer detects a `bsky.app/profile/<user>/post/<rkey>` (or at:// via facet detection) URL in the draft text; converts to an `at://` record URI, fetches the post, and stages an embed preview card (author, text, media preview, moderation-aware via ContentHider/PostAlerts) with an ✕ to remove. Only **one** embed per message. A staged embed can also arrive via route param (share-to-DM flow).
- On send, `MessageInput.embed = app.bsky.embed.record {record: {uri, cid}}`; the pending bubble renders the optimistic embed view. If the message text is exactly the post URL, the text is sent as-is (social-app keeps the text; link facets are detected server-side).
- Received messages render `messageView.embed` = `app.bsky.embed.record#view`: quoted post card (author avatar/name/handle, timestamp, rich text, image grid/external stub), moderated through the post moderation decision (blur/hide per labels); tap navigates to the thread. `viewRecord` variants `viewNotFound`/`viewBlocked`/`viewDetached` render "Deleted"/"Blocked"/unavailable stubs. `chat.bsky.embed.joinLink#view` (Catbird extension) renders an invite card — Android may stub it with a plain "Group invite" card but must not crash.
- Max message length 1000 graphemes (`MAX_DM_GRAPHEME_LENGTH`); counter appears near the limit and send is blocked beyond it.

**Acceptance criteria**: pasting a post link stages a preview within one fetch; removing the preview does not alter typed text; sent embed renders on the official app; received embed of a labeled post is blurred per moderation prefs.

**Endpoints**: `chat.bsky.convo.sendMessage` (embed union), `app.bsky.feed.getPosts` (hydrate the staged post).

### 1.9 Mute / leave / convo menu

**Behavior** (`ConvoMenu.tsx`, `mute-conversation.ts`, `leave-conversation.ts`, `LeaveConvoPrompt.tsx`):
- Convo menu (message screen top bar + list row long-press): Go to profile, Mark as read, Mute/Unmute (server-side, optimistic `muted` flip + rollback), Block/Unblock account, Report, Leave chat (confirm prompt: "Your messages will be deleted for you, but not for the other participant"; optimistic removal from all lists + rollback; navigates back if inside the convo).
- Note divergence to preserve: **MLS convos keep Catbird's local `mutedUntil` sheet** (`MuteDurationSheet.kt`); Bluesky convos must use server mute (boolean, no duration).

**Endpoints**: `muteConvo`, `unmuteConvo`, `leaveConvo`.

### 1.10 Reporting messages and conversations

**Behavior** (`components/dms/MessageContextMenu.tsx` → ReportDialog with `{view:'message', convoId, message}`, `ReportConversationDialog`, `AfterReportDialog`, `getConvoReportSubject`):
- Report a message: subject sent to `com.atproto.moderation.createReport` as `chat.bsky.convo.defs#messageRef {did: sender, convoId, messageId}` with a chosen `reasonType` (spam / harassment / other, from the moderation reason options) and optional details. After-report dialog offers Block + Leave.
- Report a conversation (from list row or convo menu): direct convos report the **last message not sent by the viewer** if one exists, else fall back to an account report (`com.atproto.admin.defs#repoRef` on the other member); after-report dialog offers leave/block.

**Acceptance criteria**: report payload validates against the lexicon (messageRef), report flow never blocks UI, after-report actions reuse 1.6/1.9 mutations.

**Endpoints**: `com.atproto.moderation.createReport`.

### 1.11 Chat settings (declaration record) & chat account data

**Behavior** (`screens/Messages/Settings.tsx`, `state/queries/messages/actor-declaration.ts`):
- "Allow direct messages from": radio Everybody / People I follow / No one, persisted as repo record `chat.bsky.actor.declaration` rkey `self` via `com.atproto.repo.putRecord` **against the PDS** (not the chat proxy). Missing record defaults to `following`. Optimistic update of the cached own-profile `associated.chat`; invalidate on error. (Fork extension: `allowGroupInvites` second radio — Catbird gateway feature; include the field pass-through, hide the UI section behind the same flag that hides group chat.)
- Chat notification toggles (new messages / new requests: off, push-only, in-app-only, both) via `chat.bsky.notification.getPreferences` / `putPreferences`.
- "Export my chat data" links to `chat.bsky.actor.exportAccountData`.
- Chats-disabled account state: see 1.3 Disabled.

**Acceptance criteria**: changing the radio immediately affects who can DM the account (verifiable from a second account); setting round-trips through an official-app login.

**Endpoints**: `com.atproto.repo.putRecord` / `deleteRecord` (`chat.bsky.actor.declaration`), `chat.bsky.notification.getPreferences`/`putPreferences`, `chat.bsky.actor.exportAccountData`.

### 1.12 Composer drafts & current-convo tracking

**Behavior** (`state/messages/message-drafts.tsx`, `current-convo-id.tsx`): per-convo draft text is saved in memory when leaving the screen and restored on return; cleared on send. A process-wide `currentConvoId` suppresses push/in-app notification noise and unread increments for the open convo.

### 1.13 Explicitly out of scope (Catbird extensions / gated)

- `chat.bsky.group.*` (group creation, join links, join requests, member management, lock status) — Catbird gateway extension mirrored in the fork; **not planned here; do not break** generated clients or unions that reference it.
- Age-assurance gating of chat (social-app `useAgeAssurance`) — no Android counterpart exists; noted as an open question.
- `chat.bsky.actor.getStatus` (chat account takedown probe) — folded into the Disabled-state handling in Task 3 only as an error branch.

---

## Part 2 — Gap Table

| # | Feature | Android status | Android reference |
|---|---------|----------------|-------------------|
| 1.1 | Convo list rows w/ preview, unread, mute icon | **Partial** — unified list renders Bluesky rows from Room cache; no menu actions on Bluesky rows, no request banner | `feature/chat/ConversationListScreen.kt`, `data/repository/UnifiedChatRepository.kt` |
| 1.1 | Convo list pagination | **Absent** — first page only (`UnifiedChatRepository.kt:68` TODO) | `data/repository/UnifiedChatRepository.kt` |
| 1.1 | Log-driven list updates | **Absent** — pull-to-refresh + manual refresh only | `feature/chat/ConversationListViewModel.kt` |
| 1.2 | getLog event bus w/ adaptive polling | **Absent** — per-screen 10 s `getMessages` re-fetch instead | `feature/chat/bluesky/BskyConversationViewModel.kt:275-311` |
| 1.3 | Convo session machine (pending queue, log ingest, tombstones) | **Partial** — optimistic send + retry + reply chips exist; single-flight ordering, log ingest, deleted-reply tombstones, blocked/disabled/request footers absent | `feature/chat/bluesky/BskyConversationViewModel.kt`, `BskyConversationScreen.kt` |
| 1.3 | getMessages / getConvo / leave / mute / updateRead plumbing | **Present** (typed client) | `data/repository/BlueskyConversationRepository.kt` |
| 1.3 | Delete message for self | **Present** (repo + context menu) | `BlueskyConversationRepository.kt:142`, `BskyConversationScreen.kt` |
| 1.3 | Read receipt on open/close (updateRead) | **Absent** — `updateRead` implemented in repo but never called from UI | `BlueskyConversationRepository.kt:185` |
| 1.4 | Reactions (add/remove, chips, detail sheet) | **Absent** (domain model has no reactions field) | `domain/model/BlueskyDMModels.kt` |
| 1.5 | getUnreadCounts + tab badge + cap semantics | **Absent** | — |
| 1.5 | updateAllRead | **Absent** | — |
| 1.6 | Requests inbox, accept/reject/block/report | **Absent** — `status` string is mapped but unused; no acceptConvo call | `BlueskyConversationRepository.kt:251`, no UI |
| 1.7 | Start Bluesky DM (new chat) | **Absent** — `NewConversationScreen` is MLS-only; `getOrCreateConversation` exists but unreached | `feature/chat/NewConversationViewModel.kt`, `BlueskyConversationRepository.kt:203` |
| 1.7 | canBeMessaged gating / getConvoAvailability / profile Message button | **Absent** (`searchUsers` hardcodes `chatDisabled=false`) | `BlueskyConversationRepository.kt:216-234` |
| 1.8 | Post embeds in DMs (compose + render) | **Absent** — `MessageInput.embed` always null; `messageView.embed` dropped in mapper | `BlueskyConversationRepository.kt:116-140,300-312` |
| 1.8 | 1000-grapheme limit | **Absent** | `BskyConversationScreen.kt` MessageInputBar |
| 1.9 | Mute/unmute, leave w/ confirm | **Present** (Bluesky convo screen menu) | `BskyConversationScreen.kt:185-230` |
| 1.10 | Message/convo reports | **Absent** for chat; `ModerationRepository.createReport` exists but raw-JSON and has no messageRef subject | `data/repository/ModerationRepository.kt:41-73` |
| 1.11 | allowIncoming declaration settings | **Absent** | `feature/settings/` (no chat settings screen) |
| 1.11 | Chat notification prefs / export data | **Absent** | — |
| 1.12 | Per-convo drafts, current-convo suppression | **Absent** (composer state dies with screen) | `BskyConversationScreen.kt` |
| — | MLS chat + unified inbox (preserve) | **Present** — must remain intact | `feature/chat/*`, `data/repository/UnifiedChatRepository.kt` |

---

## Part 3 — Implementation Plan

**Goal**: Bring Catbird Android's Bluesky DMs to functional parity with social-app: log-driven realtime, reactions, requests inbox, DM creation, post embeds, unread badges, reports, and chat settings — while preserving MLS chat and the unified inbox.

**Architecture**: A singleton `ChatEventBus` polls `chat.bsky.convo.getLog` with an adaptive interval and fans typed events out to (a) a per-convo `BskyConvoSession` state machine owned by the conversation ViewModel and (b) `UnifiedChatRepository`, which folds log events into the Room-cached Bluesky convo rows. All network I/O goes through the petrel-kotlin typed client inside `BlueskyConversationRepository`; UI stays Compose + Hilt ViewModels alongside the untouched MLS stack.

**Tech Stack**: Kotlin 2.x, Jetpack Compose M3 (+ adaptive), Hilt, Room, petrel-kotlin generated client (`blue.catbird.petrel.generated`), kotlinx.coroutines/Flow, Timber, androidx.emoji2-emojipicker, WorkManager (badge refresh), JUnit4 + MockK + Robolectric + Compose UI Test.

**Spec**: Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/08-chat.md`).

**Global Constraints**: Kotlin 2.x, 4-space indent, official code style; Compose M3 + material3-adaptive; Hilt DI; Room for caches; always the typed petrel-kotlin client (no `performRequest` JSON); Timber logging; minSdk 26 (java.time OK); Conventional Commits sealed via jj (`feat(chat): …`); never edit generated Petrel sources; preserve MLS chat, nest gateway OAuth, and `chat.bsky.group.*` compatibility.

---

### Task 1: Domain models + repository expansion (typed surface for parity)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/BlueskyDMModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/BlueskyConversationRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/BlueskyConversationRepositoryTest.kt`

**Interfaces:**
- Consumes: `blue.catbird.petrel.client.ATProtoClient`, generated `ChatBskyConvo*` types.
- Produces (added to `BlueskyConversationRepository` interface):
```kotlin
suspend fun listConversations(cursor: String? = null, status: String? = null, readState: String? = null): Result<ConvoPage>
suspend fun listConvoRequests(cursor: String? = null): Result<ConvoPage>
suspend fun acceptConversation(convoId: String): Result<String?>          // returns rev
suspend fun getConvoAvailability(memberDids: List<String>): Result<ConvoAvailability>
suspend fun addReaction(convoId: String, messageId: String, value: String): Result<BlueskyMessage>
suspend fun removeReaction(convoId: String, messageId: String, value: String): Result<BlueskyMessage>
suspend fun getUnreadCounts(): Result<UnreadCounts>
suspend fun updateAllRead(status: String): Result<Unit>                    // "accepted" | "request"
suspend fun getLog(cursor: String?): Result<ChatLogPage>
suspend fun sendMessage(convoId: String, text: String, replyToMessageId: String? = null, embed: BlueskyEmbedInput? = null): Result<BlueskyMessage>
```
- New domain types:
```kotlin
data class UnreadCounts(val accepted: Int, val requests: Int) { companion object { const val CAP = 100 } }
data class ConvoAvailability(val canChat: Boolean, val existingConvo: BlueskyConvo?)
data class BlueskyReaction(val value: String, val senderDid: String, val createdAt: Date)
data class BlueskyEmbedInput(val postUri: String, val postCid: String)
sealed interface BlueskyMessageEmbed {
    data class Post(val uri: String, val cid: String, val authorDid: String, val authorHandle: String,
                    val authorDisplayName: String?, val authorAvatarUrl: String?, val text: String,
                    val mediaCount: Int, val indexedAt: Date, val labels: List<String>) : BlueskyMessageEmbed
    data object NotFound : BlueskyMessageEmbed
    data object Blocked : BlueskyMessageEmbed
    data object Unsupported : BlueskyMessageEmbed   // joinLink & future variants render as stub
}
sealed interface ChatLogEntry {
    val rev: String; val convoId: String
    data class MessageCreated(override val rev: String, override val convoId: String, val message: BlueskyMessage) : ChatLogEntry
    data class MessageDeleted(override val rev: String, override val convoId: String, val messageId: String) : ChatLogEntry
    data class ReactionChanged(override val rev: String, override val convoId: String, val message: BlueskyMessage) : ChatLogEntry
    data class ConvoRead(override val rev: String, override val convoId: String) : ChatLogEntry
    data class ConvoAccepted(override val rev: String, override val convoId: String) : ChatLogEntry
    data class ConvoLeft(override val rev: String, override val convoId: String) : ChatLogEntry
    data class ConvoMuteChanged(override val rev: String, override val convoId: String, val muted: Boolean) : ChatLogEntry
    data class ConvoBegan(override val rev: String, override val convoId: String) : ChatLogEntry
    data class Ignored(override val rev: String, override val convoId: String) : ChatLogEntry  // group/log variants we don't act on
}
data class ChatLogPage(val entries: List<ChatLogEntry>, val cursor: String?)
```

**Depends on:** none (INFRA-3 later re-scopes the singleton per DID; keep constructor injection so that lands cleanly).

**Size:** M

**Steps:**
- [ ] Extend `BlueskyMessage` with `val reactions: List<BlueskyReaction> = emptyList()` and `val embed: BlueskyMessageEmbed? = null`; extend `BlueskyConvo` with `val lastMessageAt: Date?` convenience. Keep all existing fields — `BskyConversationScreen` must keep compiling.
- [ ] Map `ChatBskyConvoDefsMessageView.reactions` and `.embed` in `mapMessageView` (embed union: `View` → walk `AppBskyEmbedRecordView.record` union → `ViewRecord`/`ViewNotFound`/`ViewBlocked`; `ChatBskyEmbedJoinLinkView` and `Unexpected` → `Unsupported`).
- [ ] Add the new endpoint wrappers using the exact generated calls: `chat.bsky.convo.listConvoRequests(ChatBskyConvoListConvoRequestsParameters(limit, cursor))` (map only `ConvoView` union arms; skip `JoinRequestConvoView`/`Unexpected`), `acceptConvo(ChatBskyConvoAcceptConvoInput(convoId))`, `getConvoAvailability(ChatBskyConvoGetConvoAvailabilityParameters(members))`, `addReaction(ChatBskyConvoAddReactionInput(convoId, messageId, value))`, `removeReaction(...)`, `getUnreadCounts(ChatBskyConvoGetUnreadCountsParameters(includeGroupChats = false))`, `updateAllRead(ChatBskyConvoUpdateAllReadInput(status))`, `getLog(ChatBskyConvoGetLogParameters(cursor))`.
- [ ] `getLog` mapping: exhaustive `when` over `ChatBskyConvoGetLogOutputLogsUnion` producing `ChatLogEntry`; every unhandled/group arm maps to `Ignored` (never throw on `Unexpected`).
- [ ] `sendMessage`: thread `embed` through as `ChatBskyConvoDefsMessageInputEmbedUnion.Record(AppBskyEmbedRecord(record = ComAtprotoRepoStrongRef(uri, cid)))` (verify exact generated constructor names in `ChatBskyConvoDefs.kt:40-71` while implementing).
- [ ] Replace `SimpleDateFormat` in `parseIsoDate` with `java.time.Instant.parse` + `Date.from` (fixes fractional-second variance; minSdk 26 safe).
- [ ] Tests (MockK the `ATProtoClient` chat surface): representative body —
```kotlin
@Test
fun `getLog maps create delete and unknown arms`() = runTest {
    coEvery { client.chat.bsky.convo.getLog(any()) } returns responseWith(
        ChatBskyConvoGetLogOutput(cursor = "3abc", logs = listOf(createMessageLog, deleteMessageLog, groupEditLog))
    )
    val page = repo.getLog(null).getOrThrow()
    assertEquals(3, page.entries.size)
    assertTrue(page.entries[0] is ChatLogEntry.MessageCreated)
    assertTrue(page.entries[1] is ChatLogEntry.MessageDeleted)
    assertTrue(page.entries[2] is ChatLogEntry.Ignored)
    assertEquals("3abc", page.cursor)
}
```
Also test: reaction mapping preserves order; embed union `ViewNotFound` → `BlueskyMessageEmbed.NotFound`; `listConvoRequests` skips group unions.

---

### Task 2: ChatEventBus — adaptive getLog polling engine

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/chat/ChatEventBus.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/RepositoryModule.kt` (provide `@Singleton ChatEventBus`)
- Test: `app/src/test/kotlin/blue/catbird/data/chat/ChatEventBusTest.kt`

**Interfaces:**
- Consumes: `BlueskyConversationRepository.getLog`, `SessionManager` (session presence), `ProcessLifecycleOwner` (foreground/background), `@ApplicationScope CoroutineScope`.
- Produces:
```kotlin
@Singleton
class ChatEventBus @Inject constructor(
    private val repo: BlueskyConversationRepository,
    private val sessionManager: SessionManager,
    @ApplicationScope private val scope: CoroutineScope,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    sealed interface BusEvent {
        data class Logs(val entries: List<ChatLogEntry>) : BusEvent
        data object Connected : BusEvent
        data class Error(val cause: Throwable) : BusEvent
    }
    val events: SharedFlow<BusEvent>
    fun eventsFor(convoId: String): Flow<BusEvent>       // Logs filtered by convoId; Connected/Error passed through
    fun requestPollInterval(intervalMs: Long): AutoCloseable   // ref-counted; effective = min(active requests, DEFAULT)
    fun start()      // idempotent; seeds cursor via getLog(null) keeping max rev, does NOT emit that batch
    fun stop()       // logout / account switch
    fun retry()      // from Error state: resume with existing cursor, or re-seed if cursor == null
    val latestRev: String?
}
companion object {
    const val DEFAULT_POLL_MS = 60_000L
    const val ACTIVE_POLL_MS = 4_000L
    const val LIST_SCREEN_POLL_MS = 30_000L
    const val BACKGROUND_POLL_MS = 300_000L
}
```

**Depends on:** Task 1. (INFRA-3: `stop()`/`start()` are the account-switch hooks.)

**Size:** M

**Steps:**
- [ ] Poll loop: `while (isActive) { delay(effectiveInterval); tick() }` where `tick()` pages `repo.getLog(latestRev)` until `entries.isEmpty() || cursor == latestRev`, advances `latestRev` only when `entry.rev > latestRev` (String natural order — TID revs are lexicographically ordered), and emits one `Logs` batch per tick. Seed on `start()`: single `getLog(null)` call, `latestRev = page.entries.maxOfOrNull { it.rev } ?: page.cursor`, no emission.
- [ ] Interval bookkeeping: `MutableStateFlow<Map<Long /*handleId*/, Long>>`; effective interval = `min(requests.values.minOrNull() ?: DEFAULT_POLL_MS, if (appForegrounded) DEFAULT_POLL_MS else BACKGROUND_POLL_MS)`; interval change cancels the pending `delay` (use `select`/`withTimeoutOrNull` on the interval flow).
- [ ] Error path: a failed `tick` emits `Error`, pauses the loop; `retry()` (and app-foreground transitions) resumes — with the existing cursor when non-null, else re-seeds (mirrors `agent.ts recoverFromError`). Successful resume emits `Connected`.
- [ ] Lifecycle: observe `ProcessLifecycleOwner.get().lifecycle` (`DefaultLifecycleObserver.onStart/onStop`) to flip `appForegrounded`.
- [ ] Test with `runTest` virtual time + fake repo:
```kotlin
@Test
fun `cursor advances monotonically and batches are emitted`() = runTest {
    fakeRepo.enqueueSeed(rev = "3a")                       // seed batch, must not be emitted
    fakeRepo.enqueue(ChatLogEntry.MessageCreated("3b", "c1", msg))
    bus.start()
    val collected = mutableListOf<ChatEventBus.BusEvent>()
    backgroundScope.launch { bus.events.toList(collected) }
    advanceTimeBy(DEFAULT_POLL_MS + 1)
    assertEquals("3b", bus.latestRev)
    assertEquals(1, collected.filterIsInstance<ChatEventBus.BusEvent.Logs>().size)
}
```
Also test: `requestPollInterval(4_000).use { }` shortens then restores cadence; failed tick then `retry()` resumes from same cursor (no skipped fake entries); `eventsFor("c1")` drops entries for other convos.

---

### Task 3: BskyConvoSession — conversation state machine; rewire the message screen

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/chat/BskyConvoSession.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationScreen.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/chat/BskyConvoSessionTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/ui/chat/BlueskyConversationViewModelTest.kt` (extend existing)

**Interfaces:**
- Consumes: `BlueskyConversationRepository`, `ChatEventBus`, current user DID.
- Produces:
```kotlin
class BskyConvoSession(
    private val convoId: String,
    private val myDid: String,
    private val repo: BlueskyConversationRepository,
    private val bus: ChatEventBus,
    private val scope: CoroutineScope,
) {
    enum class SendFailure { NONE, RECOVERABLE, UNRECOVERABLE }
    data class State(
        val convo: BlueskyConvo? = null,
        val items: List<BlueskyMessage> = emptyList(),   // chronological; pending appended last
        val isLoading: Boolean = true,
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
        val sendFailure: SendFailure = SendFailure.NONE,
        val historyError: Boolean = false,
        val busError: Boolean = false,
        val initError: String? = null,
    )
    val state: StateFlow<State>
    fun init()                                    // getConvo + first getMessages page + bus subscription
    fun resume(); fun background()                // poll interval request/release + markRead on both
    fun send(text: String, replyToId: String? = null, embed: BlueskyEmbedInput? = null)
    fun retryFailedSends()
    fun deleteForSelf(messageId: String)
    fun loadMore()
    fun addReaction(messageId: String, value: String)     // Task 4 fills body
    fun removeReaction(messageId: String, value: String)
    fun markAccepted()                            // optimistic status flip (accept flow, Task 5)
    fun dispose()
}
val NETWORK_FAILURE_STATUSES = setOf(1, 408, 425, 429, 500, 502, 503, 504, 522, 524)
```

**Depends on:** Task 1, Task 2.

**Size:** L

**Steps:**
- [ ] Internal stores mirroring the agent: `pastMessages: LinkedHashMap<String, BlueskyMessage>`, `newMessages: LinkedHashMap<String, BlueskyMessage>`, `pending: ArrayDeque<PendingSend>`, `deleted: MutableSet<String>`; `snapshot()` composes `State.items` = past + new + pending-as-BlueskyMessage(isPending=true), applying reply-tombstoning: if `msg.repliedTo?.id in deleted` replace with `repliedTo.copy(isUnavailable = true, textPreview = "")`, and filtering `deleted`.
- [ ] Sequential send queue: single worker coroutine drains `pending`; success removes the temp entry and puts the server message into `newMessages`; failure classifies via the thrown exception's HTTP status (repository surfaces `AtpResponseException(status)`; if petrel throws a different type, wrap at the repo boundary in Task 1) into `RECOVERABLE` (pause queue, keep items, `retryFailedSends()` resumes; also auto-resume on `BusEvent.Connected`) or `UNRECOVERABLE` (mark items failed, no retry). Blank text with no embed is a no-op. Sending while `convo.status == "request"` optimistically flips it to `accepted`.
- [ ] Log ingestion (`bus.eventsFor(convoId)` collected on `scope`): `MessageCreated` → if id in `pastMessages` replace, else remove same id from `newMessages` and append (log order wins over send-response order); `MessageDeleted` → remove from both + add to `deleted`; `ReactionChanged` → replace wholesale wherever present; `ConvoMuteChanged`/`ConvoAccepted` → patch `convo`.
- [ ] `resume()` acquires `bus.requestPollInterval(ACTIVE_POLL_MS)` and fires `repo.updateRead(convoId)` (fire-and-forget, log on failure); `background()` closes the handle and fires `updateRead` again; > 5 min backgrounded triggers a full `init()` refresh on next resume (store `lastActiveAt`).
- [ ] `deleteForSelf`: optimistic `deleted.add`, then `repo.deleteMessage` with 2 retries (`repeat(2)` with 1 s backoff); rollback on final failure.
- [ ] `loadMore` backwards pagination with `historyError` + retry, matching current cursor handling; keep 50/page.
- [ ] ViewModel: replace polling (`startPolling`/`stopPolling`/`pollMessages`) and hand-rolled optimistic send with a session instance created in `init` from `SavedStateHandle` convoId; expose `session.state` mapped into the existing `BskyConversationUiState` (add `sendFailure`, `busError`, `isRequest: Boolean`, `blockedByMember: Boolean` placeholder for Task 9). Wire `DisposableEffect`/lifecycle in the screen to `resume()`/`background()`.
- [ ] Screen: add error banner rows for `busError` ("Reconnect") and `sendFailure == RECOVERABLE` ("Message failed to send — Retry") above the composer; failed pending bubbles get error tint.
- [ ] Tests (fake repo + fake bus as `MutableSharedFlow`): representative body —
```kotlin
@Test
fun `log create replaces optimistic send result and preserves log order`() = runTest {
    session.init(); advanceUntilIdle()
    fakeRepo.nextSendReturns(serverMessage(id = "m9", text = "hi"))
    session.send("hi"); advanceUntilIdle()
    assertEquals(listOf("m9"), session.state.value.items.map { it.id })
    bus.emit(Logs(listOf(ChatLogEntry.MessageCreated(rev = "3z", convoId = "c1", message = serverMessage(id = "m9", text = "hi")))))
    advanceUntilIdle()
    assertEquals(1, session.state.value.items.count { it.id == "m9" })   // no duplicate
}
```
Also test: recoverable failure pauses queue and `retryFailedSends` drains in order; delete tombstones a replied-to parent; 5xx vs 400 classification; updateRead called on resume and background.

---

### Task 4: Reactions — session ops + message UI

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/chat/BskyConvoSession.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/MessageActionsSheet.kt` (long-press sheet: quick reactions row + Reply/Copy/Delete/Report)
- Create: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/ReactionComponents.kt` (chips row, reactions detail bottom sheet)
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationScreen.kt`
- Modify: `app/gradle` deps via `gradle/libs.versions.toml` (add `androidx.emoji2:emoji2-emojipicker`)
- Test: `app/src/test/kotlin/blue/catbird/data/chat/BskyConvoSessionReactionTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/chat/ReactionChipsTest.kt` (Compose UI)

**Interfaces:**
- Consumes: Task 3 session; `repo.addReaction`/`removeReaction`.
- Produces: session methods implemented —
```kotlin
fun addReaction(messageId: String, value: String)   // value: one grapheme; throws-to-state MaxReactions when own count >= 5
fun removeReaction(messageId: String, value: String)
fun toggleReaction(messageId: String, value: String) // convenience used by chips
```
plus `@Composable fun ReactionChipsRow(message: BlueskyMessage, myDid: String, onToggle: (String) -> Unit, onShowDetail: () -> Unit)`.

**Depends on:** Task 3.

**Size:** M

**Steps:**
- [ ] Session: optimistic add — no-op if identical own reaction exists; block when `message.reactions.count { it.senderDid == myDid } >= 5` (surface `snackbarMessage = "Maximum of 5 reactions"` in state); append `BlueskyReaction(value, myDid, now)`, call repo, on success replace message with server view, on failure restore prior message. Remove mirrors it. Grapheme validation: `BreakIterator.getCharacterInstance()` count == 1.
- [ ] UI: long-press bubble opens `MessageActionsSheet` (`ModalBottomSheet`): quick row 👍 😆 ❤️ 😢 😮 + "+" → `EmojiPickerView` in an `AndroidView`; actions list keeps existing Reply/Copy/Delete-for-me entries (move from the current inline `DropdownMenu` at `BskyConversationScreen.kt:338`) and adds Report (Task 9 wires it).
- [ ] Chips row under bubble: grouped by value, count, own-highlight (`MaterialTheme.colorScheme.primaryContainer`), tap = toggle, long-press = detail sheet listing sender names resolved from `uiState.members` (fallback: DID tail). 48 dp min touch targets per app a11y rules.
- [ ] Hide reaction affordances entirely when `uiState.isRequest` (parity: requests have no reactions).
- [ ] JVM test:
```kotlin
@Test
fun `sixth own reaction is blocked client-side`() = runTest {
    seedMessage(id = "m1", reactions = (1..5).map { BlueskyReaction("$it", myDid, now) })
    session.addReaction("m1", "🔥"); advanceUntilIdle()
    coVerify(exactly = 0) { repo.addReaction(any(), any(), any()) }
    assertEquals(5, currentMessage("m1").reactions.size)
}
```
Compose test: chips render counts and toggling own chip calls `onToggle` with the chip value.

---### Task 5: Requests inbox + accept/reject flows

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/chat/requests/ChatRequestsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/chat/requests/ChatRequestsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (+`CHAT_REQUESTS = "chat_requests"`), `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/ConversationListScreen.kt` (requests banner row)
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationScreen.kt` + `BskyConversationViewModel.kt` (request footer: Accept / Reject replacing composer)
- Test: `app/src/test/kotlin/blue/catbird/feature/chat/requests/ChatRequestsViewModelTest.kt`

**Interfaces:**
- Consumes: `repo.listConvoRequests`, `repo.acceptConversation`, `repo.leaveConversation`, `repo.updateAllRead("request")`, `ChatEventBus.events`, `ModerationRepository` (Task 9 subject), profile block via existing `ProfileRepository` (verify it exposes `block(did)`; if absent add `suspend fun blockActor(did: String): Result<Unit>` there using the typed `app.bsky.graph.block` record `com.atproto.repo.createRecord`).
- Produces:
```kotlin
data class ChatRequestsUiState(
    val requests: List<BlueskyConvo> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val hasUnread: Boolean = false,
)
class ChatRequestsViewModel {
    fun accept(convoId: String)
    fun reject(convoId: String)                      // leaveConvo
    fun rejectAndBlock(convoId: String, did: String) // block then leave
    fun markAllRead()
    fun refresh()
}
```

**Depends on:** Task 1, Task 2 (banner refresh), Task 3 (`markAccepted` in-screen), Task 9 (report entry — footer's Report menu item lands there).

**Size:** L

**Steps:**
- [ ] ViewModel: load + paginate `listConvoRequests`; collect `bus.events` and refresh (throttle 500 ms via `sample`) on any `Logs` batch; `accept` = optimistic remove from `requests` + `repo.acceptConversation`, rollback + snackbar on failure; `reject` = optimistic remove + `leaveConversation`; `rejectAndBlock` chains block → leave, rolling back on either failure.
- [ ] Screen: M3 list; row = requester avatar/name/handle + last message preview + Accept (filled tonal) / Reject (`DropdownMenu`: "Delete for me", "Block account", "Report" — report enabled after Task 9); top-bar action "Mark all read" visible when `hasUnread`; empty state icon + "No chat requests"; row tap navigates to `Routes.bskyConversation(id)`.
- [ ] Conversation request footer: when `uiState.isRequest`, replace `MessageInputBar` with `RequestFooter(onAccept, onRejectMenu)`; Accept calls `viewModel.accept()` → `session.markAccepted()` + repo call, swapping in the composer optimistically; Reject mirrors the inbox menu and pops back on completion. Sending is impossible until accepted except that `markAccepted()` is also invoked by `session.send` (Task 3 already flips status) — keep the footer replaced only while `status == "request"`.
- [ ] Banner in unified list: above the list when `requestCount > 0`, show overlapping requester avatars (max 3) + "N chat requests" + chevron → `CHAT_REQUESTS`. Count from Task 6's `UnreadCountsHolder.requests` combined with a lightweight first-page `listConvoRequests` fetch for avatars. **MLS rows and existing list behavior untouched.**
- [ ] Test:
```kotlin
@Test
fun `accept optimistically removes request and rolls back on failure`() = runTest {
    coEvery { repo.listConvoRequests(null) } returns Result.success(pageOf(convo("c1", status = "request")))
    coEvery { repo.acceptConversation("c1") } returns Result.failure(IOException())
    vm.refresh(); advanceUntilIdle()
    vm.accept("c1")
    assertTrue(vm.uiState.value.requests.isEmpty())        // optimistic
    advanceUntilIdle()
    assertEquals(listOf("c1"), vm.uiState.value.requests.map { it.id })  // rolled back
    assertNotNull(vm.uiState.value.error)
}
```

---

### Task 6: Unread counts, badge, and convo-list parity (pagination + log-driven cache)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/chat/UnreadCountsHolder.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/UnifiedChatRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/ConversationListViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/ConversationListScreen.kt` (Bluesky row long-press menu)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (or the adaptive navigation-suite item builder) — chat destination badge
- Test: `app/src/test/kotlin/blue/catbird/data/chat/UnreadCountsHolderTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/ui/chat/UnifiedChatRepositoryLogFoldTest.kt`

**Interfaces:**
- Consumes: `repo.getUnreadCounts`, `ChatEventBus`, `BlueskyConversationDao`, INFRA-4 (`PostShadowManager` pattern reference only — chat keeps its own shadow since subjects are convos, not posts).
- Produces:
```kotlin
@Singleton
class UnreadCountsHolder @Inject constructor(...) {
    val counts: StateFlow<UnreadCounts>          // capped values; 100 == "99+"
    fun refresh()
    fun optimisticConvoRead(status: String?)     // decrement unless >= CAP
}
// UnifiedChatRepository additions:
suspend fun refreshBluesky(fullPagination: Boolean = true): Result<Unit>   // pages listConvos(status="accepted") to exhaustion (cap 10 pages)
fun onLogBatch(entries: List<ChatLogEntry>)      // folds log entries into Room rows
suspend fun setConvoRead(convoId: String)        // updateRead + zero Room unread
suspend fun leaveBlueskyConvo(convoId: String): Result<Unit>
suspend fun setBlueskyMuted(convoId: String, muted: Boolean): Result<Unit>
```

**Depends on:** Task 1, Task 2.

**Size:** M

**Steps:**
- [ ] `UnreadCountsHolder`: refresh on start, on every bus `Logs` batch (throttled 500 ms), and on app foreground; expose to navigation badge (`Badge { Text(if (accepted >= 100) "99+" else "$accepted") }` on the chat `NavigationSuite` item — badge shows `accepted + requests` combined with MLS unread from `ConversationDao`, preserving the unified-inbox spirit).
- [ ] Fix the `UnifiedChatRepository.kt:68` TODO: loop `listConversations(cursor, status = "accepted")` until `cursor == null` (max 10 pages), then `replaceAll`. Filter: rows with `status == "request"` are **excluded** from the unified list (they live in the requests inbox now).
- [ ] `onLogBatch` (subscribed once from a Hilt-injected initializer or `ConversationListViewModel`): `MessageCreated` → update row preview/lastActivityAt/unread+1 (skip unread increment when `CurrentConvoTracker.current == convoId` — see Task 11), `ConvoRead` → unread 0, `ConvoLeft` → delete row, `ConvoMuteChanged` → flip, `ConvoAccepted`/`ConvoBegan` → trigger single-convo `getConversation` fetch and upsert. All Room writes through `BlueskyConversationDao`.
- [ ] Bluesky row long-press menu in `ConversationListScreen`: Mark as read (`setConvoRead`), Mute/Unmute (`setBlueskyMuted`, optimistic Room flip + rollback), Leave chat (confirm dialog quoting parity copy), Go to profile (navigate to other member). MLS rows keep their existing menu (`MuteDurationSheet` etc.) — branch on `UnifiedConversation` subtype.
- [ ] `ConversationListViewModel`: acquire `bus.requestPollInterval(LIST_SCREEN_POLL_MS)` while the list is resumed; keep `refresh()` (pull-to-refresh) calling full-pagination `refreshBluesky` + MLS sync unchanged.
- [ ] Tests: holder cap semantics —
```kotlin
@Test
fun `optimistic decrement never touches capped counter`() = runTest {
    holder.setForTest(UnreadCounts(accepted = 100, requests = 2))
    holder.optimisticConvoRead(status = "accepted")
    assertEquals(100, holder.counts.value.accepted)
    holder.optimisticConvoRead(status = "request")
    assertEquals(1, holder.counts.value.requests)
}
```
Robolectric Room test: `onLogBatch(MessageCreated)` bumps `lastActivityAt` and re-orders the flow emission.

---

### Task 7: Start a Bluesky DM — new-chat flow, availability, profile Message button

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/NewConversationScreen.kt` (add "Chat type" segmented control: Encrypted (MLS) | Bluesky DM; MLS path byte-for-byte unchanged)
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/NewConversationViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/BlueskyConversationRepository.kt` (`searchUsers` gains gating data)
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt` + its ViewModel (Message button)
- Test: `app/src/test/kotlin/blue/catbird/feature/chat/NewConversationViewModelTest.kt`

**Interfaces:**
- Consumes: `repo.getOrCreateConversation` (exists), `repo.getConvoAvailability`, typeahead search.
- Produces:
```kotlin
// NewConversationViewModel additions
enum class ChatKind { MLS, BLUESKY }
data class NewConversationUiState(/* existing fields */ val kind: ChatKind = ChatKind.MLS,
    val createdBlueskyConvoId: String? = null)
fun setKind(kind: ChatKind)
fun startBlueskyDm(did: String)      // availability check -> getConvoForMembers -> createdBlueskyConvoId
// canBeMessaged, as pure function for reuse + tests:
fun canBeMessaged(allowIncoming: String?, followedByViewer: Boolean): Boolean =
    when (allowIncoming) { "none" -> false; "all" -> true; "following", null -> followedByViewer; else -> false }
```

**Depends on:** Task 1. (INFRA-2 not required; gating uses profile data directly.)

**Size:** M

**Steps:**
- [ ] `searchUsers`: switch to full `searchActorsTypeahead` profile mapping carrying `associated.chat.allowIncoming` (from `AppBskyActorDefsProfileAssociatedChat`) and `viewer.followedBy != null`; populate `BlueskyProfile.chatDisabled = !canBeMessaged(...)` instead of the current hardcoded `false` (`BlueskyConversationRepository.kt:230`).
- [ ] Bluesky tab in new-chat: single-select people list (no multi-select/group name — DMs are 1:1); rows with `chatDisabled` render dimmed with "Can't be messaged" subtitle and are not tappable.
- [ ] `startBlueskyDm`: `getConvoAvailability([did])` → if `existingConvo != null` navigate straight to it; else if `canChat` call `getOrCreateConversation([did])`; else snackbar "This account can't receive your messages". Navigation via `createdBlueskyConvoId` → `Routes.bskyConversation(id)` collected in the screen.
- [ ] Profile Message button: in profile header actions, shown when viewing another user and `canBeMessaged(profile.associated.chat.allowIncoming, profile.viewer.followedBy)`; on tap run the same `startBlueskyDm` path (extract it into a small `StartBlueskyDmUseCase` under `domain/` if the profile VM can't depend on the chat VM).
- [ ] Test:
```kotlin
@Test
fun `startBlueskyDm reuses existing convo from availability`() = runTest {
    coEvery { repo.getConvoAvailability(listOf("did:plc:bob")) } returns
        Result.success(ConvoAvailability(canChat = true, existingConvo = convo(id = "c42")))
    vm.startBlueskyDm("did:plc:bob"); advanceUntilIdle()
    assertEquals("c42", vm.uiState.value.createdBlueskyConvoId)
    coVerify(exactly = 0) { repo.getOrCreateConversation(any()) }
}
```
Plus pure-function table test for `canBeMessaged` (none/all/following/unset/garbage × followedBy).

---

### Task 8: Post embeds in DMs — compose, send, render, share-to-DM

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/MessageEmbed.kt` (staged-embed detection + preview composable + received-embed card)
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationScreen.kt` (composer staging bar, bubble embed rendering, grapheme limit)
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt` — only if it lacks a typed single-post fetch; else Create: `app/src/main/kotlin/blue/catbird/data/repository/PostLookupRepository.kt` with `suspend fun getPost(uri: String): Result<EmbeddedPostPreview>` over `app.bsky.feed.getPosts`
- Modify: post overflow/share menu (`app/src/main/kotlin/blue/catbird/feature/home/` post item actions) — "Send via direct message" entry opening a recipient picker reusing Task 7's people list, then navigating with `Routes.bskyConversation(convoId)` + a `pendingEmbedUri` nav argument
- Test: `app/src/test/kotlin/blue/catbird/feature/chat/MessageEmbedDetectorTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/chat/MessageEmbedCardTest.kt`

**Interfaces:**
- Consumes: Task 3 session `send(..., embed)`, Task 1 `BlueskyEmbedInput`/`BlueskyMessageEmbed`, INFRA-2 `ModerationEngine.moderatePost` for blur/hide of embedded posts, Task 7 people list.
- Produces:
```kotlin
object MessageEmbedDetector {
    private val POST_URL = Regex("""https?://(?:www\.)?bsky\.app/profile/([^/]+)/post/([A-Za-z0-9]+)""")
    /** Returns the at:// record uri for the first bsky.app post link in [text], else null. */
    fun detectPostUri(text: String): String?      // "at://<handleOrDid>/app.bsky.feed.post/<rkey>"
}
data class EmbeddedPostPreview(val uri: String, val cid: String, val authorDid: String, val authorHandle: String,
    val authorDisplayName: String?, val authorAvatarUrl: String?, val text: String, val mediaCount: Int,
    val indexedAt: Date, val labels: List<String>)
// UiState additions
data class BskyConversationUiState(/* existing */ val stagedEmbed: EmbeddedPostPreview? = null,
    val isResolvingEmbed: Boolean = false, val graphemeCount: Int = 0)
fun onComposerTextChanged(text: String)   // runs detector, resolves preview, counts graphemes
fun clearStagedEmbed()                     // user removed; suppress re-detection of the same uri until text changes
```

**Depends on:** Task 1, Task 3, Task 7 (picker), INFRA-2.

**Size:** L

**Steps:**
- [ ] Detector + handle→DID: pass the handle segment through as-is in the at:// URI (`getPosts` accepts handle-based at:// URIs; the response carries the canonical URI + cid used for the embed ref).
- [ ] Staging: on text change (debounced 300 ms) run detector; if a new URI found and not user-dismissed, fetch via `getPosts(AppBskyFeedGetPostsParameters(uris = listOf(AtUri(uri))))`, map first `PostView` to `EmbeddedPostPreview` (`mediaCount` from embed images/video; `labels` from `postView.labels` values). Show staging card above the input: author line, 2-line text, media count chip, ✕ button. One embed max — a second link is ignored while one is staged.
- [ ] Send: `session.send(text, replyToId, BlueskyEmbedInput(preview.uri /* canonical from PostView.uri */, preview.cid))`; clear staged state; pending bubble renders the preview card optimistically.
- [ ] Render received `BlueskyMessageEmbed.Post`: card inside bubble (border, author avatar+name, text, "N images" chip); run INFRA-2 `moderatePost` on the hydrated data — blur/hide per decision with "Show" reveal; tap navigates `Routes.thread(uri)`. `NotFound` → "Deleted post" stub; `Blocked` → "Blocked post"; `Unsupported` → neutral "Unsupported attachment" (covers joinLink without breaking the Catbird extension).
- [ ] Grapheme limit: `BreakIterator`-based count; show `count/1000` label when count > 900 in error color past 1000; disable send beyond 1000.
- [ ] Share-to-DM: post overflow menu item → recipient picker (Task 7 list in a bottom sheet) → `startBlueskyDm(did)` → navigate with `pendingEmbedUri = post.uri`; `BskyConversationViewModel` reads the nav arg from `SavedStateHandle` and stages it on init.
- [ ] Detector test:
```kotlin
@Test
fun `detects bsky app post url and builds record uri`() {
    val uri = MessageEmbedDetector.detectPostUri("look https://bsky.app/profile/alice.bsky.social/post/3kabc123 wow")
    assertEquals("at://alice.bsky.social/app.bsky.feed.post/3kabc123", uri)
    assertNull(MessageEmbedDetector.detectPostUri("https://bsky.app/profile/alice.bsky.social/lists/xyz"))
}
```
Compose test: `NotFound` embed renders "Deleted post"; labeled preview under a hide-decision shows blur scrim.

---

### Task 9: Reports + block-aware conversation states; migrate ModerationRepository off raw JSON

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ModerationRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/` (extend `ReportSubject` sealed type)
- Create: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/ReportMessageDialog.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/MessageActionsSheet.kt` (Report entry), `BskyConversationScreen.kt` (convo menu Report; blocked footer), `BskyConversationViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ModerationRepositoryTest.kt`

**Interfaces:**
- Consumes: generated `ComAtprotoModerationCreateReport` typed call, `ChatBskyConvoDefs` messageRef type, profile viewer state (blocking/blockedBy) via `ProfileRepository`.
- Produces:
```kotlin
sealed interface ReportSubject {
    data class Post(val uri: String, val cid: String) : ReportSubject          // existing
    data class Account(val did: String) : ReportSubject                        // existing
    data class ChatMessage(val did: String, val convoId: String, val messageId: String) : ReportSubject  // new
}
// unchanged signature, typed implementation:
suspend fun createReport(reasonType: String, subject: ReportSubject, reason: String?): Result<Unit>
// ViewModel:
fun reportMessage(messageId: String, reasonType: String, details: String?)
fun reportConversation(reasonType: String, details: String?)   // last-other-party-message else Account subject (spec 1.10)
data class BskyConversationUiState(/* existing */ val blockedByMe: Boolean = false, val blockedMe: Boolean = false)
fun toggleBlockOtherMember()
```

**Depends on:** Task 3 (sheet), Task 4 (sheet file), Task 5 (request reject → report).

**Size:** M

**Steps:**
- [ ] Rewrite `ModerationRepositoryImpl.createReport` on `atProtoClient.com.atproto.moderation.createReport(ComAtprotoModerationCreateReportInput(reasonType, reason, subject))` with the subject union arm for each `ReportSubject` case (`ComAtprotoRepoStrongRef`, `ComAtprotoAdminDefsRepoRef`, `ChatBskyConvoDefsMessageRef(did, convoId, messageId)` — verify the generated union arm name in `ComAtprotoModerationCreateReport.kt` while implementing; the lexicon includes messageRef in the subject union). **Also migrate `getMutedAccounts`/`getBlockedAccounts`/`muteActor`/`unmuteActor` in this file off `performRequest` to the typed `app.bsky.graph` calls — this file is touched, so the raw-JSON debt goes with it.**
- [ ] `ReportMessageDialog`: reason radio list (spam, harassment, unwanted sexual content, rule violation, other → `com.atproto.moderation.defs#reason...` constants), optional details field (300 chars), submit → `createReport`; on success show after-report `AlertDialog` offering "Block account" (`toggleBlockOtherMember`) and "Leave chat" (existing leave).
- [ ] Convo-level report per spec 1.10: pick last message where `!isFromMe` → `ChatMessage` subject; else `Account(otherMember.did)`.
- [ ] Blocked footer: ViewModel loads other member's profile viewer state on init (1:1 convos only); when `blockedByMe || blockedMe`, screen swaps the composer for the parity footer text + Unblock button (only when `blockedByMe`) + Leave button; sending is disabled. Refresh viewer state after `toggleBlockOtherMember`.
- [ ] Test:
```kotlin
@Test
fun `chat message report serializes messageRef subject`() = runTest {
    repo.createReport("com.atproto.moderation.defs#reasonSpam",
        ReportSubject.ChatMessage(did = "did:plc:x", convoId = "c1", messageId = "m1"), reason = null)
    coVerify { client.com.atproto.moderation.createReport(match {
        val subj = it.subject; subj is ComAtprotoModerationCreateReportInputSubjectUnion.MessageRef &&
            subj.value.convoId == "c1" && subj.value.messageId == "m1"
    }) }
}
```

---

### Task 10: Chat settings — allowIncoming declaration + chat notification prefs

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ChatSettingsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ChatSettingsViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/ChatSettingsRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` + `CatbirdNavHost.kt` + settings index screen (add "Chat" entry)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ChatSettingsRepositoryTest.kt`

**Interfaces:**
- Consumes: `com.atproto.repo.putRecord`/`getRecord` typed calls (**must target the PDS session, not the chat proxy** — same `ATProtoClient` gateway path used for other repo writes), `chat.bsky.notification.getPreferences`/`putPreferences`, `SessionManager` for own DID.
- Produces:
```kotlin
enum class AllowIncoming(val wire: String) { ALL("all"), FOLLOWING("following"), NONE("none");
    companion object { fun fromWire(s: String?) = entries.firstOrNull { it.wire == s } ?: FOLLOWING } }
interface ChatSettingsRepository {
    suspend fun getDeclaration(): Result<AllowIncoming>                 // getRecord; missing record -> FOLLOWING
    suspend fun setDeclaration(allowIncoming: AllowIncoming): Result<Unit>  // putRecord rkey "self", preserving existing allowGroupInvites field
    suspend fun getNotificationPrefs(): Result<ChatNotificationPrefs>
    suspend fun setNotificationPrefs(prefs: ChatNotificationPrefs): Result<Unit>
}
data class ChatNotificationPrefs(val newMessagesPush: Boolean, val newMessagesList: Boolean,
                                 val requestsPush: Boolean, val requestsList: Boolean)
```

**Depends on:** Task 1 (none hard); INFRA-1 not involved (declaration is a repo record, not a preference blob).

**Size:** M

**Steps:**
- [ ] Repository: `getRecord(collection = "chat.bsky.actor.declaration", repo = myDid, rkey = "self")` decoding `ChatBskyActorDeclaration`; treat 400/RecordNotFound as default `FOLLOWING`. `setDeclaration` reads current record first and writes `ChatBskyActorDeclaration(allowIncoming = value.wire, allowGroupInvites = existing?.allowGroupInvites)` via `putRecord` — **preserving the Catbird gateway's `allowGroupInvites` field untouched**. Map notification prefs through `ChatBskyNotificationGetPreferences`/`PutPreferences` generated types (`includePush`/`includeList`-style fields per the generated `ChatBskyNotificationDefs`; align names during implementation).
- [ ] ViewModel: load both on init; radio change = optimistic UI + `setDeclaration`, revert + snackbar on failure; toggles likewise.
- [ ] Screen: M3 radio group "Allow new messages from" (Everybody / People I follow / No one) with the parity helper text ("You can continue ongoing conversations regardless of which setting you choose."); "Notifications" section with the two toggle pairs. No `allowGroupInvites` UI (gateway extension; hidden until the group-chat feature ships on Android).
- [ ] Test:
```kotlin
@Test
fun `missing declaration record defaults to following and set preserves group invites`() = runTest {
    coEvery { client.com.atproto.repo.getRecord(any()) } throws recordNotFound()
    assertEquals(AllowIncoming.FOLLOWING, repo.getDeclaration().getOrThrow())
    coEvery { client.com.atproto.repo.getRecord(any()) } returns recordWith(ChatBskyActorDeclaration("all", allowGroupInvites = "following"))
    repo.setDeclaration(AllowIncoming.NONE)
    coVerify { client.com.atproto.repo.putRecord(match {
        (it.record as ChatBskyActorDeclaration).let { r -> r.allowIncoming == "none" && r.allowGroupInvites == "following" }
    }) }
}
```

---

### Task 11: Drafts, current-convo tracking, and notification suppression

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/chat/CurrentConvoTracker.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/chat/MessageDraftStore.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/chat/bluesky/BskyConversationViewModel.kt` + `BskyConversationScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/notifications/NotificationActionHandler.kt` (suppress chat notifications for the open convo)
- Test: `app/src/test/kotlin/blue/catbird/data/chat/MessageDraftStoreTest.kt`

**Interfaces:**
```kotlin
@Singleton class CurrentConvoTracker @Inject constructor() {
    private val _current = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> get() = _current
    fun enter(convoId: String); fun leave(convoId: String)   // leave only clears if still current
}
@Singleton class MessageDraftStore @Inject constructor() {   // in-memory, session-scoped (parity: not persisted)
    fun get(convoId: String): String
    fun set(convoId: String, draft: String)
    fun clear(convoId: String)
}
```

**Depends on:** Task 3, Task 6 (unread-increment suppression reads the tracker).

**Size:** S

**Steps:**
- [ ] ViewModel: restore draft into composer state on init; save on `onCleared`/`background()`; clear on successful queue append. `enter`/`leave` from the session `resume`/`background` hooks.
- [ ] `UnifiedChatRepository.onLogBatch` (Task 6) and the FCM chat-message path in `NotificationActionHandler` consult `CurrentConvoTracker.current` to skip unread increments and skip posting a system notification for the open convo.
- [ ] Test: draft survives VM recreation via the singleton store; `leave("a")` after `enter("b")` does not clear `"b"`.

---

### Dependency order

```
Task 1 (models/repo)
  ├─→ Task 2 (event bus) ─→ Task 3 (convo session) ─→ Task 4 (reactions)
  │                         │                          └→ Task 9 (reports/block, uses actions sheet)
  │                         └→ Task 11 (drafts/current-convo)
  ├─→ Task 6 (unread + list parity)   [needs Task 2; Task 11 for suppression]
  ├─→ Task 5 (requests)               [needs Task 2, 3; report entry finalized by Task 9]
  ├─→ Task 7 (start DM)               [independent after Task 1]
  └─→ Task 8 (post embeds)            [needs Task 3, 7; INFRA-2 for moderation of embedded posts]
Task 10 (chat settings)               [independent after Task 1]
```
Suggested execution: 1 → 2 → 3 → {4, 6, 7, 11 in parallel} → 5 → 8 → 9 → 10.

### Total size estimate

2 L + 1 L (Task 8) + 6 M + 1 S ≈ **8–11 engineer-days** of implementation + test time (Tasks 3, 5, 8 are the long poles).

### Risks

1. **getLog semantics**: rev ordering is assumed lexicographic (TIDs). If the gateway proxies logs with non-TID revs, cursor monotonicity breaks — verify against the live gateway early in Task 2 (a 30-second probe with two accounts).
2. **Error-type surface of petrel-kotlin**: recoverable/unrecoverable send classification needs an HTTP status from the thrown exception; if the generated client only returns `response.data == null` without status, Task 1 must add a thin `ChatApiException(status)` wrapper at the repo boundary before Task 3 starts.
3. **Chat proxy vs PDS routing** (Task 10): `putRecord` for the declaration must not go through the chat service proxy headers. Confirm how `ATProtoClient` routes `com.atproto.repo.*` under the nest gateway before wiring; a mis-routed write fails opaquely.
4. **Unified list regression risk**: Task 6 rewrites `UnifiedChatRepository` refresh; MLS flow (`conversationDao.getConversationsWithDetails`) must be verifiably untouched — keep the existing `UnifiedChatViewModelTest`/`BlueskyConversationListViewModelTest` green as the guard.
5. **Group-union drift**: the Catbird gateway may add log/union variants; every union `when` must have a non-throwing else arm (`Ignored`/`Unsupported`) — enforced by tests in Tasks 1 and 5.
6. **INFRA-3 interaction**: `ChatEventBus`, `UnreadCountsHolder`, `MessageDraftStore`, `CurrentConvoTracker` are `@Singleton`s keyed implicitly to the active session; account switching must call `stop()`/reset. Coordinate the reset hook with the 01-infra multi-account task before shipping multi-account.
7. **Emoji picker dependency** adds ~1 MB; if size-sensitive, fall back to a fixed curated grid (parity's quick row + a 60-emoji grid) without the androidx artifact.

### Open questions for Josh

- Should the Messages tab badge combine MLS unread + Bluesky accepted + Bluesky requests into one number (current unified-inbox philosophy), or mirror social-app exactly (accepted only on the tab, requests only on the inbox row)?
- New-chat UX: segmented "Encrypted / Bluesky DM" control (proposed) vs. defaulting to Bluesky DM with an "Encrypted chat" upsell — which matches the Catbird product direction?
- Age-assurance chat gating exists in the fork (`useAgeAssurance`) with no Android counterpart — in scope for a later area or intentionally skipped?
- Chat notification prefs (Task 10) call `chat.bsky.notification.putPreferences` — confirm the nest gateway proxies that namespace today; otherwise ship the declaration radio only.
