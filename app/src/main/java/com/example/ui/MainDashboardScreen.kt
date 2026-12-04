package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.KeySessionState
import com.example.overlay.OverlayStateStore

enum class DashboardTab {
    SCANNER,
    PAGES,
    ADMIN
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainDashboardScreen(
    viewModel: AccessViewModel,
    sessionState: KeySessionState,
    hasOverlayPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onStartOverlayBubble: () -> Unit,
    onStopOverlayBubble: () -> Unit,
    onSelectWatchArea: () -> Unit,
    onClearWatchArea: () -> Unit,
    onOpenFloatingWeb: () -> Unit,
    onSwitchKey: () -> Unit
) {
    val isAdmin = sessionState is KeySessionState.UnlockedAdmin
    var selectedTab by rememberSaveable { mutableStateOf(DashboardTab.SCANNER) }
    if (!isAdmin && selectedTab == DashboardTab.ADMIN) {
        selectedTab = DashboardTab.SCANNER
    }

    BackHandler(enabled = selectedTab != DashboardTab.SCANNER) {
        selectedTab = DashboardTab.SCANNER
    }

    val isOverlayRunning by OverlayStateStore.isOverlayRunning.collectAsStateWithLifecycle()
    val isOcrWatching by OverlayStateStore.isOcrWatching.collectAsStateWithLifecycle()
    val watchRegion by OverlayStateStore.watchRegionNormalized.collectAsStateWithLifecycle()
    val detectedCodes by OverlayStateStore.detectedCodes.collectAsStateWithLifecycle()
    val webPages by OverlayStateStore.webPages.collectAsStateWithLifecycle()
    val lastBanner by OverlayStateStore.lastStatusBanner.collectAsStateWithLifecycle()

    val adminKeysState by viewModel.adminKeysState.collectAsStateWithLifecycle()
    val nowMillis by viewModel.nowMillis.collectAsStateWithLifecycle()
    val adminActionMessage by viewModel.adminActionMessage.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium
                        )
                        val badgeText = when (sessionState) {
                            is KeySessionState.UnlockedAdmin -> "ADMIN · PERMANENT"
                            is KeySessionState.UnlockedMember -> {
                                val rem = (sessionState.key.expiresAtMillis - nowMillis).coerceAtLeast(0L)
                                "KEY ${sessionState.key.keyCode} · ${formatDurationRemaining(rem)}"
                            }
                            else -> ""
                        }
                        if (badgeText.isNotEmpty()) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isAdmin) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (isAdmin) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.primaryContainer
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onSwitchKey,
                        modifier = Modifier.testTag("switch_key_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = stringResource(R.string.lock_key_button),
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                windowInsets = WindowInsets.navigationBars
            ) {
                NavigationBarItem(
                    selected = selectedTab == DashboardTab.SCANNER,
                    onClick = { selectedTab = DashboardTab.SCANNER },
                    icon = { Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_scanner)) },
                    modifier = Modifier.testTag("nav_scanner_tab"),
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == DashboardTab.PAGES,
                    onClick = { selectedTab = DashboardTab.PAGES },
                    icon = { Icon(Icons.Rounded.Web, contentDescription = null) },
                    label = { Text("${stringResource(R.string.tab_pages)} (${webPages.size})") },
                    modifier = Modifier.testTag("nav_pages_tab"),
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
                if (isAdmin) {
                    NavigationBarItem(
                        selected = selectedTab == DashboardTab.ADMIN,
                        onClick = { selectedTab = DashboardTab.ADMIN },
                        icon = { Icon(Icons.Rounded.AdminPanelSettings, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_admin)) },
                        modifier = Modifier.testTag("nav_admin_tab"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.secondary,
                            selectedTextColor = MaterialTheme.colorScheme.secondary,
                            indicatorColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                DashboardTab.SCANNER -> ScannerHubTab(
                    hasOverlayPermission = hasOverlayPermission,
                    isOverlayRunning = isOverlayRunning,
                    isOcrWatching = isOcrWatching,
                    watchRegion = watchRegion,
                    detectedCodes = detectedCodes,
                    lastBanner = lastBanner,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onStartOverlayBubble = onStartOverlayBubble,
                    onStopOverlayBubble = onStopOverlayBubble,
                    onSelectWatchArea = onSelectWatchArea,
                    onClearWatchArea = onClearWatchArea,
                    onOpenFloatingWeb = onOpenFloatingWeb,
                    onClearHistory = { OverlayStateStore.clearHistoryAndRearm() }
                )
                DashboardTab.PAGES -> WebPagesTab(
                    hasOverlayPermission = hasOverlayPermission,
                    pages = webPages,
                    onOpenFloatingWeb = onOpenFloatingWeb,
                    onAddPage = { OverlayStateStore.addWebPage() },
                    onRemovePage = { OverlayStateStore.removeWebPage(it) },
                    onResetBatch = { OverlayStateStore.resetPageBatch() }
                )
                DashboardTab.ADMIN -> {
                    if (isAdmin) {
                        AdminKeysTab(
                            keysState = adminKeysState,
                            nowMillis = nowMillis,
                            actionMessage = adminActionMessage,
                            onDismissMessage = { viewModel.clearAdminMessage() },
                            onCreateKey = { label, mins, custom ->
                                viewModel.createTimedKey(label, mins, custom)
                            },
                            onAdjustDuration = { code, mins ->
                                viewModel.adjustKeyDuration(code, mins)
                            },
                            onSetActive = { code, active ->
                                viewModel.setKeyActive(code, active)
                            },
                            onDeleteKey = { code ->
                                viewModel.deleteKey(code)
                            }
                        )
                    }
                }
            }
        }
    }
}
