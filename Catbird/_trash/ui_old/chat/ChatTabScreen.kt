package blue.catbird.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.conversation.ConversationListScreen
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Root chat tab — unified experience for Bluesky DMs and MLS encrypted groups.
 *
 * Preserves existing unread-badge propagation, tab semantics, and callback routing while
 * giving the container a more expressive, token-driven hierarchy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTabScreen(
  onMlsConversationClick: (String) -> Unit,
  onNewMlsConversationClick: () -> Unit,
  onSettingsClick: () -> Unit,
  onChatRequestsClick: () -> Unit,
  onBlueskyConversationClick: (String) -> Unit,
  onNewBlueskyMessageClick: () -> Unit,
  onUnreadCountChanged: (Int) -> Unit = {},
  viewModel: UnifiedChatViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val totalUnread by viewModel.totalUnreadCount.collectAsStateWithLifecycle()
  val spacing = CatbirdTheme.spacing

  LaunchedEffect(Unit) {
    viewModel.refreshDmUnreadCount()
    viewModel.refreshMlsUnreadCount()
  }

  LaunchedEffect(totalUnread) {
    onUnreadCountChanged(totalUnread)
  }

  val selectedTabIndex = when (uiState.activeTab) {
    ChatTab.MESSAGES -> 0
    ChatTab.GROUPS -> 1
  }

  Scaffold(
    topBar = {
      CatbirdTopAppBar(
        title = "Chat",
        centerAligned = false,
        actions = {
          IconButton(
            onClick = onChatRequestsClick,
            modifier = Modifier.semantics { contentDescription = "Chat Requests" },
          ) {
            Icon(
              imageVector = CatbirdIcons.messageSquare,
              contentDescription = "Chat Requests",
            )
          }
          IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.semantics { contentDescription = "Settings" },
          ) {
            Icon(
              imageVector = Icons.Default.MoreVert,
              contentDescription = "Settings",
            )
          }
        },
      )
    },
    floatingActionButton = {
      ChatTabFab(
        activeTab = uiState.activeTab,
        onNewDmClick = onNewBlueskyMessageClick,
        onNewGroupClick = onNewMlsConversationClick,
      )
    },
    containerColor = MaterialTheme.colorScheme.background,
    contentColor = MaterialTheme.colorScheme.onBackground,
  ) { scaffoldPadding ->
    CatbirdContentPane(
      modifier = Modifier
        .fillMaxSize()
        .padding(scaffoldPadding),
    ) {
      Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(spacing.medium),
      ) {
        ChatSwitcherCard(
          activeTab = uiState.activeTab,
          dmUnreadCount = uiState.dmUnreadCount,
          mlsUnreadCount = uiState.mlsUnreadCount,
          selectedTabIndex = selectedTabIndex,
          onSelectMessages = { viewModel.selectTab(ChatTab.MESSAGES) },
          onSelectGroups = { viewModel.selectTab(ChatTab.GROUPS) },
          modifier = Modifier
            .fillMaxWidth()
            .padding(
              start = spacing.screenHorizontal,
              end = spacing.screenHorizontal,
              top = spacing.medium,
            ),
        )

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        ) {
          when (uiState.activeTab) {
            ChatTab.MESSAGES -> {
              BlueskyConversationListScreen(
                onConversationClick = onBlueskyConversationClick,
                onNewMessageClick = onNewBlueskyMessageClick,
              )
            }
            ChatTab.GROUPS -> {
              ConversationListScreen(
                onConversationClick = onMlsConversationClick,
                onNewConversationClick = onNewMlsConversationClick,
                onSettingsClick = onSettingsClick,
                onChatRequestsClick = onChatRequestsClick,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ChatSwitcherCard(
  activeTab: ChatTab,
  dmUnreadCount: Int,
  mlsUnreadCount: Int,
  selectedTabIndex: Int,
  onSelectMessages: () -> Unit,
  onSelectGroups: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val totalUnread = dmUnreadCount + mlsUnreadCount
  val subtitle = when (activeTab) {
    ChatTab.MESSAGES -> "Bounce between quick Bluesky check-ins and encrypted rooms from one workspace."
    ChatTab.GROUPS -> "Encrypted groups stay in focus while your Bluesky inbox remains one tap away."
  }

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.primaryContainer,
    tonalElevation = CatbirdTheme.elevation.level2,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.large),
    ) {
      BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactLayout = maxWidth < 560.dp

        if (compactLayout) {
          Column(verticalArrangement = Arrangement.spacedBy(spacing.medium)) {
            WorkspaceNarrative(
              activeTab = activeTab,
              subtitle = subtitle,
            )
            Row(
              horizontalArrangement = Arrangement.spacedBy(spacing.small),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              WorkspaceChip(
                icon = if (activeTab == ChatTab.MESSAGES) CatbirdIcons.messageSquare else Icons.Default.Lock,
                text = if (activeTab == ChatTab.MESSAGES) "Direct messages" else "Encrypted groups",
              )
              WorkspaceChip(
                text = if (totalUnread == 1) "1 unread" else "$totalUnread unread",
              )
            }
          }
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.large),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            WorkspaceNarrative(
              activeTab = activeTab,
              subtitle = subtitle,
              modifier = Modifier.weight(1f),
            )
            Column(
              horizontalAlignment = Alignment.End,
              verticalArrangement = Arrangement.spacedBy(spacing.small),
            ) {
              WorkspaceChip(
                icon = CatbirdIcons.messageSquare,
                text = if (dmUnreadCount == 1) "1 DM unread" else "$dmUnreadCount DMs unread",
              )
              WorkspaceChip(
                icon = Icons.Default.Lock,
                text = if (mlsUnreadCount == 1) "1 group unread" else "$mlsUnreadCount groups unread",
              )
            }
          }
        }
      }

      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        ) {
          Text(
            text = "Switch surfaces",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.84f),
            modifier = Modifier.padding(
              start = spacing.large,
              end = spacing.large,
              top = spacing.medium,
            ),
          )

          TabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = Modifier.fillMaxWidth(),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            divider = {},
            indicator = { tabPositions ->
              if (selectedTabIndex < tabPositions.size) {
                TabRowDefaults.SecondaryIndicator(
                  modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTabIndex]),
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
              }
            },
          ) {
            Tab(
              selected = selectedTabIndex == 0,
              onClick = onSelectMessages,
              selectedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              unselectedContentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
            ) {
              ChatTabLabel(
                label = "Messages",
                badgeCount = dmUnreadCount,
                selected = selectedTabIndex == 0,
              )
            }
            Tab(
              selected = selectedTabIndex == 1,
              onClick = onSelectGroups,
              selectedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              unselectedContentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
            ) {
              ChatTabLabel(
                label = "Groups",
                badgeCount = mlsUnreadCount,
                selected = selectedTabIndex == 1,
                showLockIcon = true,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun WorkspaceNarrative(
  activeTab: ChatTab,
  subtitle: String,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.xSmall),
  ) {
    Text(
      text = when (activeTab) {
        ChatTab.MESSAGES -> "Messages and groups, together"
        ChatTab.GROUPS -> "Private conversations, one home"
      },
      style = MaterialTheme.typography.titleLarge,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.84f),
    )
  }
}

@Composable
private fun WorkspaceChip(
  text: String,
  icon: ImageVector? = null,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
  ) {
    Row(
      modifier = Modifier.padding(
        horizontal = spacing.medium,
        vertical = spacing.xSmall,
      ),
      horizontalArrangement = Arrangement.spacedBy(spacing.xSmall),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      icon?.let {
        Icon(
          imageVector = it,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }
      Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )
    }
  }
}

@Composable
private fun ChatTabLabel(
  label: String,
  badgeCount: Int,
  selected: Boolean,
  showLockIcon: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val contentColor = if (selected) {
    MaterialTheme.colorScheme.onPrimaryContainer
  } else {
    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
  }

  Row(
    modifier = modifier.padding(vertical = spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (showLockIcon) {
      Icon(
        imageVector = Icons.Default.Lock,
        contentDescription = "Encrypted",
        modifier = Modifier.size(16.dp),
        tint = contentColor,
      )
      Spacer(modifier = Modifier.width(spacing.xSmall))
    }

    Text(
      text = label,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      color = contentColor,
    )

    if (badgeCount > 0) {
      Spacer(modifier = Modifier.width(spacing.small))
      Badge(
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
      ) {
        Text(
          text = if (badgeCount > 99) "99+" else badgeCount.toString(),
          style = MaterialTheme.typography.labelSmall,
        )
      }
    }
  }
}

@Composable
private fun ChatTabFab(
  activeTab: ChatTab,
  onNewDmClick: () -> Unit,
  onNewGroupClick: () -> Unit,
) {
  val (onClick, label) = when (activeTab) {
    ChatTab.MESSAGES -> onNewDmClick to "New message"
    ChatTab.GROUPS -> onNewGroupClick to "New group"
  }

  ExtendedFloatingActionButton(
    onClick = onClick,
    modifier = Modifier.semantics { contentDescription = label },
    containerColor = MaterialTheme.colorScheme.primary,
    contentColor = MaterialTheme.colorScheme.onPrimary,
    icon = {
      Icon(
        imageVector = Icons.Default.Add,
        contentDescription = null,
      )
    },
    text = {
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
      )
    },
  )
}
