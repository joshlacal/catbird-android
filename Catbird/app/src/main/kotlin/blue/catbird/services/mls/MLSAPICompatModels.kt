package blue.catbird.services.mls

import com.atproto.core.types.ATProtocolDate
import com.atproto.core.types.ATProtocolURI
import com.atproto.core.types.DID

data class BlueCatbirdMlsGetCommitsCommitMessage(
  val epoch: Int = 0,
  val commit: ByteArray = byteArrayOf(),
)

data class BlueCatbirdMlsGetExpectedConversationsOutput(
  val conversations: List<BlueCatbirdMlsGetExpectedConversationsExpectedConversation>,
)

data class BlueCatbirdMlsGetExpectedConversationsExpectedConversation(
  val convoId: String,
  val name: String,
  val memberCount: Int,
  val shouldBeInGroup: Boolean,
  val lastActivity: ATProtocolDate?,
  val needsRejoin: Boolean,
  val deviceInGroup: Boolean?,
)

data class BlueCatbirdMlsGetReportsReportView(
  val id: String,
  val reporterDid: DID,
  val reportedDid: DID,
  val encryptedContent: ByteArray,
  val createdAt: ATProtocolDate,
  val status: String,
  val resolvedBy: DID?,
  val resolvedAt: ATProtocolDate?,
)

data class BlueCatbirdMlsCheckBlocksBlockRelationship(
  val blockerDid: DID,
  val blockedDid: DID,
  val createdAt: ATProtocolDate,
  val blockUri: ATProtocolURI?,
)

data class BlueCatbirdMlsCheckBlocksOutput(
  val blocks: List<BlueCatbirdMlsCheckBlocksBlockRelationship>,
  val checkedAt: ATProtocolDate,
)

data class BlueCatbirdMlsHandleBlockChangeAffectedConvo(
  val convoId: String,
  val action: String,
  val adminNotified: Boolean,
  val notificationSentAt: ATProtocolDate?,
)

data class BlueCatbirdMlsGetKeyPackageStatusConsumedPackageView(
  val keyPackageHash: String,
  val usedInGroup: String?,
  val consumedAt: ATProtocolDate,
  val cipherSuite: String?,
)

data class BlueCatbirdMlsGetKeyPackageStatusOutput(
  val totalUploaded: Int,
  val available: Int,
  val consumed: Int,
  val reserved: Int?,
  val consumedPackages: List<BlueCatbirdMlsGetKeyPackageStatusConsumedPackageView>?,
  val cursor: String?,
)

data class BlueCatbirdMlsGetAdminStatsOutput(
  val unsupported: Boolean = true,
)
