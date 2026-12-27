package blue.catbird.feature.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateAllowUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowingRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateListRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateMentionRule
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveSheetWidth

data class ListRef(
    val uri: String,
    val name: String,
    val avatar: String? = null,
)

fun List<ThreadgateSetting>.toAllowUnion(): List<AppBskyFeedThreadgateAllowUnion>? {
    if (any { it is ThreadgateSetting.Nobody }) {
        return emptyList()
    }
    if (all { it is ThreadgateSetting.Everybody }) {
        return null
    }
    return mapNotNull { setting ->
        when (setting) {
            is ThreadgateSetting.Mention -> AppBskyFeedThreadgateAllowUnion.MentionRule(AppBskyFeedThreadgateMentionRule())
            is ThreadgateSetting.Following -> AppBskyFeedThreadgateAllowUnion.FollowingRule(AppBskyFeedThreadgateFollowingRule())
            is ThreadgateSetting.Followers -> AppBskyFeedThreadgateAllowUnion.FollowerRule(AppBskyFeedThreadgateFollowerRule())
            is ThreadgateSetting.ListRule ->
                AppBskyFeedThreadgateAllowUnion.ListRule(
                    AppBskyFeedThreadgateListRule(list = ATProtocolURI(setting.listUri)),
                )
            is ThreadgateSetting.Everybody, is ThreadgateSetting.Nobody -> null
        }
    }
}

fun List<ThreadgateSetting>.toActorDefsAllowUnion(): List<AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion>? {
    if (any { it is ThreadgateSetting.Nobody }) {
        return emptyList()
    }
    if (all { it is ThreadgateSetting.Everybody }) {
        return null
    }
    return mapNotNull { setting ->
        when (setting) {
            is ThreadgateSetting.Mention ->
                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.MentionRule(
                    AppBskyFeedThreadgateMentionRule(),
                )
            is ThreadgateSetting.Following ->
                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowingRule(
                    AppBskyFeedThreadgateFollowingRule(),
                )
            is ThreadgateSetting.Followers ->
                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowerRule(
                    AppBskyFeedThreadgateFollowerRule(),
                )
            is ThreadgateSetting.ListRule ->
                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.ListRule(
                    AppBskyFeedThreadgateListRule(list = ATProtocolURI(setting.listUri)),
                )
            is ThreadgateSetting.Everybody, is ThreadgateSetting.Nobody -> null
        }
    }
}

fun threadgateSettingsFromPref(pref: AppBskyActorDefsPostInteractionSettingsPref?): Pair<List<ThreadgateSetting>, Boolean> {
    if (pref == null) {
        return Pair(listOf(ThreadgateSetting.Everybody), false)
    }

    val rules = pref.threadgateAllowRules
    val settings =
        when {
            rules == null -> listOf(ThreadgateSetting.Everybody)
            rules.isEmpty() -> listOf(ThreadgateSetting.Nobody)
            else -> {
                val mapped =
                    rules.mapNotNull { rule ->
                        when (rule) {
                            is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.MentionRule ->
                                ThreadgateSetting.Mention
                            is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowingRule ->
                                ThreadgateSetting.Following
                            is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowerRule ->
                                ThreadgateSetting.Followers
                            is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.ListRule ->
                                ThreadgateSetting.ListRule(
                                    rule.value.list.toString(),
                                )
                            is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.Unexpected -> null
                        }
                    }
                mapped.ifEmpty { listOf(ThreadgateSetting.Everybody) }
            }
        }

    val quotesDisabled =
        pref.postgateEmbeddingRules?.any {
            it is AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule
        } == true

    return Pair(settings, quotesDisabled)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PostInteractionSettingsForm(
    settings: List<ThreadgateSetting>,
    quotesDisabled: Boolean,
    myLists: List<ListRef>,
    replySettingsDisabled: Boolean = false,
    onChange: (List<ThreadgateSetting>, quotesDisabled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEverybody = settings.any { it is ThreadgateSetting.Everybody }
    val isNobody = settings.any { it is ThreadgateSetting.Nobody }
    val isMention = settings.any { it is ThreadgateSetting.Mention }
    val isFollowing = settings.any { it is ThreadgateSetting.Following }
    val isFollowers = settings.any { it is ThreadgateSetting.Followers }
    val selectedListUris = settings.filterIsInstance<ThreadgateSetting.ListRule>().map { it.listUri }.toSet()

    fun updateReplyRules(toggle: ThreadgateSetting) {
        val nextSettings =
            when (toggle) {
                is ThreadgateSetting.Everybody -> listOf(ThreadgateSetting.Everybody)
                is ThreadgateSetting.Nobody -> listOf(ThreadgateSetting.Nobody)
                else -> {
                    val currentRules =
                        settings
                            .filterNot {
                                it is ThreadgateSetting.Everybody || it is ThreadgateSetting.Nobody
                            }.toMutableList()

                    val exists =
                        when (toggle) {
                            is ThreadgateSetting.ListRule ->
                                currentRules.any {
                                    it is ThreadgateSetting.ListRule &&
                                        it.listUri == toggle.listUri
                                }
                            else -> currentRules.any { it::class == toggle::class }
                        }

                    if (exists) {
                        when (toggle) {
                            is ThreadgateSetting.ListRule ->
                                currentRules.removeAll {
                                    it is ThreadgateSetting.ListRule &&
                                        it.listUri == toggle.listUri
                                }
                            else -> currentRules.removeAll { it::class == toggle::class }
                        }
                    } else {
                        currentRules.add(toggle)
                    }

                    if (currentRules.isEmpty()) {
                        listOf(ThreadgateSetting.Everybody)
                    } else {
                        currentRules
                    }
                }
            }
        onChange(nextSettings, quotesDisabled)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.composer_quote_settings),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp),
                )

                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(
                                value = !quotesDisabled,
                                role = Role.Switch,
                                onValueChange = { onChange(settings, !it) },
                            ).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.composer_allow_quote_posts),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text =
                                if (!quotesDisabled) {
                                    stringResource(
                                        R.string.composer_anyone_can_quote_your_post,
                                    )
                                } else {
                                    stringResource(R.string.composer_quote_posts_disabled_for_this_post)
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = !quotesDisabled,
                        onCheckedChange = null,
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.composer_who_can_reply),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp),
                )

                if (replySettingsDisabled) {
                    Text(
                        text = stringResource(R.string.composer_reply_settings_are_chosen_by_the),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        FilterChip(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            selected = isEverybody,
                            onClick = { updateReplyRules(ThreadgateSetting.Everybody) },
                            label = { Text(stringResource(R.string.composer_everybody)) },
                            shape = CircleShape,
                            leadingIcon =
                                if (isEverybody) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                        )

                        FilterChip(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            selected = isNobody,
                            onClick = { updateReplyRules(ThreadgateSetting.Nobody) },
                            label = { Text(stringResource(R.string.composer_nobody)) },
                            shape = CircleShape,
                            leadingIcon =
                                if (isNobody) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                        )

                        FilterChip(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            selected = isMention,
                            onClick = { updateReplyRules(ThreadgateSetting.Mention) },
                            label = { Text(stringResource(R.string.composer_mentioned_users)) },
                            shape = CircleShape,
                            leadingIcon =
                                if (isMention) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                        )

                        FilterChip(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            selected = isFollowing,
                            onClick = { updateReplyRules(ThreadgateSetting.Following) },
                            label = { Text(stringResource(R.string.composer_users_you_follow)) },
                            shape = CircleShape,
                            leadingIcon =
                                if (isFollowing) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                        )

                        FilterChip(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            selected = isFollowers,
                            onClick = { updateReplyRules(ThreadgateSetting.Followers) },
                            label = { Text(stringResource(R.string.composer_your_followers)) },
                            shape = CircleShape,
                            leadingIcon =
                                if (isFollowers) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                        )

                        myLists.forEach { list ->
                            val isSelected = selectedListUris.contains(list.uri)
                            FilterChip(
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                selected = isSelected,
                                onClick = { updateReplyRules(ThreadgateSetting.ListRule(list.uri)) },
                                label = { Text(stringResource(R.string.composer_list, list.name)) },
                                shape = CircleShape,
                                leadingIcon =
                                    if (isSelected) {
                                        { Icon(Icons.Default.Check, contentDescription = null) }
                                    } else {
                                        null
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostInteractionSettingsSheet(
    settings: List<ThreadgateSetting>,
    quotesDisabled: Boolean,
    myLists: List<ListRef>,
    isDirty: Boolean = false,
    replySettingsDisabled: Boolean = false,
    onChange: (List<ThreadgateSetting>, quotesDisabled: Boolean) -> Unit,
    onSave: (persistAsDefault: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var setAsDefault by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = AdaptiveDimensions.MaxSheetWidth,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(
            modifier =
                Modifier
                    .adaptiveSheetWidth()
                    .padding(horizontal = 24.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding(),
        ) {
            Text(
                text = stringResource(R.string.composer_post_interaction_settings),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            PostInteractionSettingsForm(
                settings = settings,
                quotesDisabled = quotesDisabled,
                myLists = myLists,
                replySettingsDisabled = replySettingsDisabled,
                onChange = onChange,
            )

            if (isDirty) {
                Spacer(modifier = Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .toggleable(
                                value = setAsDefault,
                                role = Role.Checkbox,
                                onValueChange = { setAsDefault = it },
                            ),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = setAsDefault,
                            onCheckedChange = null,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.composer_save_as_default_for_future_posts),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = {
                    onSave(setAsDefault)
                    onDismiss()
                },
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
            ) {
                Text(stringResource(R.string.common_done))
            }
        }
    }
}
