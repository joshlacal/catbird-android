package blue.catbird.feature.onboarding

import blue.catbird.data.prefs.model.InterestCatalog
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem

enum class OnboardingStep {
    INTERESTS,
    SUGGESTED_ACCOUNTS,
    SUGGESTED_STARTER_PACKS,
}

data class InterestCategory(
    val id: String,
    val label: String,
    val emoji: String,
)

val DEFAULT_INTEREST_CATEGORIES: List<InterestCategory> =
    InterestCatalog.CANONICAL_TAGS.map { tag ->
        InterestCategory(
            id = tag.id,
            label = tag.label,
            emoji = tag.emoji,
        )
    }

data class OnboardingUiState(
    val currentStep: OnboardingStep = OnboardingStep.INTERESTS,
    val selectedInterests: Set<String> = emptySet(),
    val availableInterests: List<InterestCategory> = DEFAULT_INTEREST_CATEGORIES,
    val suggestedAccounts: List<ProfileView> = emptyList(),
    val followedDids: Set<String> = emptySet(),
    val inFlightFollowDids: Set<String> = emptySet(),
    val followRecordUris: Map<String, String> = emptyMap(),
    val suggestedStarterPacks: List<StarterPackItem> = emptyList(),
    val followedStarterPackUris: Set<String> = emptySet(),
    val followingPackUris: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isCompleted: Boolean = false,
    val error: String? = null,
    val actionError: String? = null,
)
