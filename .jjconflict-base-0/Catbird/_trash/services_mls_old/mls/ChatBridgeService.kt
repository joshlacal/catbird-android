package blue.catbird.services.mls

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.BlueskyConversationRepository
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Result of an upgrade eligibility check for a Bluesky DM conversation.
 */
sealed interface UpgradeEligibility {
  /** The 1:1 DM can be upgraded to an encrypted MLS group. */
  data class Eligible(
    val convoId: String,
    val otherMemberDid: String,
    val otherMemberHandle: String?,
  ) : UpgradeEligibility

  /** Upgrade is not available, with a reason. */
  data class Ineligible(val reason: String) : UpgradeEligibility
}

/**
 * Bridges Bluesky native DMs and MLS encrypted groups.
 *
 * Detects when a 1:1 Bluesky DM conversation can be "upgraded" to an
 * end-to-end encrypted MLS group with the same participant, and
 * orchestrates the creation of that group.
 */
@Singleton
class ChatBridgeService @Inject constructor(
  private val blueskyRepository: BlueskyConversationRepository,
  private val mlsClient: MLSClient,
  private val apiClient: MLSAPIClient,
  private val authRepository: AuthRepository,
) {
  companion object {
    private const val TAG = "ChatBridgeService"
  }

  /**
   * Check whether a Bluesky DM conversation is eligible for MLS upgrade.
   *
   * A conversation is eligible if:
   * 1. It's a 1:1 DM (exactly 2 members)
   * 2. The other member has key packages uploaded (MLS-capable device)
   */
  suspend fun checkUpgradeEligibility(convoId: String): UpgradeEligibility {
    val currentDid = (authRepository.authState.value as? AuthState.Authenticated)?.did
      ?: return UpgradeEligibility.Ineligible("Not authenticated")

    val convoResult = blueskyRepository.getConversation(convoId)
    val convo = convoResult.getOrNull()
      ?: return UpgradeEligibility.Ineligible("Could not load conversation")

    // Only 1:1 DMs can be upgraded
    if (convo.members.size != 2) {
      return UpgradeEligibility.Ineligible("Group DMs cannot be upgraded (${convo.members.size} members)")
    }

    val otherMember = convo.members.firstOrNull { it.did != currentDid }
      ?: return UpgradeEligibility.Ineligible("Could not identify other member")

    // Check if the other user has MLS key packages available
    return try {
      val (packages, missing) = apiClient.getKeyPackages(listOf(otherMember.did))
      val hasMlsCapability = packages.isNotEmpty() &&
        (missing == null || otherMember.did !in missing)
      if (hasMlsCapability) {
        UpgradeEligibility.Eligible(
          convoId = convoId,
          otherMemberDid = otherMember.did,
          otherMemberHandle = otherMember.handle,
        )
      } else {
        UpgradeEligibility.Ineligible("${otherMember.effectiveDisplayName} doesn't have an MLS-capable device")
      }
    } catch (e: Exception) {
      Timber.w(e, "$TAG: Failed to check key packages for ${otherMember.did}")
      UpgradeEligibility.Ineligible("Could not verify MLS capability")
    }
  }

  /**
   * Create an MLS group with the same participant as the given Bluesky DM.
   *
   * @param convoId Bluesky conversation ID to upgrade from
   * @return Result with the new MLS group ID as a hex string
   */
  suspend fun upgradeToEncrypted(convoId: String): Result<String> {
    val eligibility = checkUpgradeEligibility(convoId)
    if (eligibility !is UpgradeEligibility.Eligible) {
      return Result.failure(
        IllegalStateException(
          "Conversation not eligible: ${(eligibility as UpgradeEligibility.Ineligible).reason}"
        )
      )
    }

    val currentDid = (authRepository.authState.value as? AuthState.Authenticated)?.did
      ?: return Result.failure(IllegalStateException("Not authenticated"))

    return try {
      Timber.i("$TAG: Upgrading DM $convoId to MLS group with ${eligibility.otherMemberDid}")
      val groupIdBytes = mlsClient.createGroup(userDID = currentDid)
      val groupIdHex = groupIdBytes.joinToString("") { "%02x".format(it) }
      Timber.i("$TAG: MLS group created: $groupIdHex")
      Result.success(groupIdHex)
    } catch (e: Exception) {
      Timber.e(e, "$TAG: Failed to create MLS group for upgrade")
      Result.failure(e)
    }
  }
}
