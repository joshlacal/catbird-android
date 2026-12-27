package blue.catbird.feature.moderation.inbox

import androidx.annotation.StringRes
import blue.catbird.R
import blue.catbird.data.auth.sendAs
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.ToolsOzoneInboxAppealActionedSubjectActionRef
import blue.catbird.petrel.generated.ToolsOzoneInboxAppealActionedSubjectInput
import blue.catbird.petrel.generated.ToolsOzoneInboxAppealActionedSubjectInputActionUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxAppealActionedSubjectInputSubjectUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsNotificationPreferences
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewDetail
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxGetAccountStatusParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxGetActionedSubjectParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxGetNotificationPreferencesParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxGetReportParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxGetUnreadCountParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxListActionedSubjectsParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxListNotificationsParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxListReportsParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxPutNotificationPreferencesInput
import blue.catbird.petrel.generated.ToolsOzoneInboxUpdateSeenInput
import blue.catbird.petrel.generated.appealActionedSubject
import blue.catbird.petrel.generated.getAccountStatus
import blue.catbird.petrel.generated.getActionedSubject
import blue.catbird.petrel.generated.getNotificationPreferences
import blue.catbird.petrel.generated.getReport
import blue.catbird.petrel.generated.getUnreadCount
import blue.catbird.petrel.generated.listActionedSubjects
import blue.catbird.petrel.generated.listNotifications
import blue.catbird.petrel.generated.listReports
import blue.catbird.petrel.generated.putNotificationPreferences
import blue.catbird.petrel.generated.tools
import blue.catbird.petrel.generated.updateSeen
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject

internal class InboxException(
    @StringRes val explanation: Int,
) : Exception()

internal fun <T : Any> ATProtoResponse<T>.requireInboxData(): T {
    if (responseCode in 200..299 && data != null) return checkNotNull(data)
    val error =
        errorBody?.let { body ->
            val response = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            (response?.get("error") as? JsonPrimitive)?.content
        }
    val message =
        when {
            error == "NotFound" -> R.string.inbox_not_found
            error in setOf("MethodNotImplemented", "XRPCNotSupported", "NotImplemented") ||
                responseCode in setOf(404, 405, 501) -> R.string.inbox_unsupported
            responseCode in setOf(401, 403) ||
                error in
                setOf(
                    "AuthRequired",
                    "Forbidden",
                    "InsufficientScope",
                    "ScopeMissing",
                    "MissingJwt",
                    "BadJwt",
                    "InvalidToken",
                    "ExpiredToken",
                ) -> R.string.inbox_refused
            error == "AlreadyAppealed" -> R.string.inbox_already_appealed
            error in setOf("AppealWindowExpired", "NotAppealable", "InvalidAppealSubject") -> R.string.inbox_no_appeal
            else -> R.string.inbox_load_error
        }
    throw InboxException(message)
}

class ModerationInboxRepository
    @Inject
    constructor(
        private val client: ATProtoClient,
    ) {
        init {
            client.setServiceDID("did:plc:ar7c4by46qjdydhdevvrndac#atproto_labeler", "tools.ozone.inbox")
        }

        private val inbox get() = client.tools.ozone.inbox

        suspend fun counts(did: String) =
            client.sendAs(did) {
                inbox.getUnreadCount(ToolsOzoneInboxGetUnreadCountParameters()).requireInboxData().unreadCounts
            }

        suspend fun standing(did: String) =
            client.sendAs(did) {
                inbox.getAccountStatus(ToolsOzoneInboxGetAccountStatusParameters()).requireInboxData()
            }

        internal suspend fun page(
            did: String,
            section: InboxSection,
            cursor: String?,
        ): InboxPage =
            client.sendAs(did) {
                when (section) {
                    InboxSection.Activity ->
                        inbox
                            .listNotifications(
                                ToolsOzoneInboxListNotificationsParameters(limit = PAGE_SIZE, cursor = cursor, unreadOnly = false),
                            ).requireInboxData()
                            .let { InboxPage(it.notifications.map { row -> row.row() }, it.cursor) }
                    InboxSection.Actions ->
                        inbox
                            .listActionedSubjects(
                                ToolsOzoneInboxListActionedSubjectsParameters(limit = PAGE_SIZE, cursor = cursor),
                            ).requireInboxData()
                            .let { InboxPage(it.subjects.map { row -> row.row() }, it.cursor) }
                    InboxSection.Reports ->
                        inbox
                            .listReports(
                                ToolsOzoneInboxListReportsParameters(limit = PAGE_SIZE, cursor = cursor),
                            ).requireInboxData()
                            .let { InboxPage(it.reports.map { row -> row.row() }, it.cursor) }
                }
            }

        internal suspend fun markSeen(
            did: String,
            section: InboxSection,
        ) = client.sendAs(did) {
            inbox.updateSeen(ToolsOzoneInboxUpdateSeenInput(sections = section.seenSections)).requireInboxData()
        }

        internal suspend fun detail(
            did: String,
            target: InboxTarget,
        ) = client.sendAs(did) {
            when (target) {
                is InboxTarget.Report ->
                    InboxDetail.Report(
                        inbox.getReport(ToolsOzoneInboxGetReportParameters(id = target.id)).requireInboxData(),
                    )
                is InboxTarget.Subject ->
                    InboxDetail.Subject(
                        inbox
                            .getActionedSubject(
                                ToolsOzoneInboxGetActionedSubjectParameters(subject = URI.parse(target.identifier)),
                            ).requireInboxData(),
                    )
            }
        }

        internal suspend fun preview(
            did: String,
            target: InboxContextTarget,
        ) = client.sendAs(did) {
            client.fetchInboxPreview(target)
        }

        suspend fun preferences(did: String) =
            client.sendAs(did) {
                inbox.getNotificationPreferences(ToolsOzoneInboxGetNotificationPreferencesParameters()).requireInboxData().preferences
            }

        suspend fun save(
            did: String,
            value: ToolsOzoneInboxDefsNotificationPreferences,
        ) = client.sendAs(did) {
            inbox
                .putNotificationPreferences(
                    ToolsOzoneInboxPutNotificationPreferencesInput(reports = value.reports, account = value.account, labels = value.labels),
                ).requireInboxData()
                .preferences
        }

        suspend fun appeal(
            did: String,
            detail: ToolsOzoneInboxDefsSubjectViewDetail,
            reason: String,
        ) = client.sendAs(did) {
            if ("appeal" !in detail.availableActions.orEmpty()) throw InboxException(R.string.inbox_no_appeal)
            val subject =
                when (val ref = detail.subject) {
                    is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.RepoRef ->
                        ToolsOzoneInboxAppealActionedSubjectInputSubjectUnion.RepoRef(
                            ref.value,
                        )
                    is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.StrongRef ->
                        ToolsOzoneInboxAppealActionedSubjectInputSubjectUnion
                            .StrongRef(
                                ref.value,
                            )
                    is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.Unexpected -> throw InboxException(R.string.inbox_no_appeal)
                }
            // Action history is ordered newest first by the lexicon.
            val action = detail.actions.firstOrNull { it.reversedAt == null }
            inbox
                .appealActionedSubject(
                    ToolsOzoneInboxAppealActionedSubjectInput(
                        action =
                            action?.let {
                                ToolsOzoneInboxAppealActionedSubjectInputActionUnion.ActionRef(
                                    ToolsOzoneInboxAppealActionedSubjectActionRef(it.id),
                                )
                            },
                        subject = subject,
                        reason = reason.trim().ifEmpty { null },
                    ),
                ).requireInboxData()
        }

        private companion object {
            const val PAGE_SIZE = 30
        }
    }
