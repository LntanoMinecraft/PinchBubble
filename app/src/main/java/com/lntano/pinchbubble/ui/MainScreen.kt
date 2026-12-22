package com.lntano.pinchbubble.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lntano.pinchbubble.BuildConfig
import com.lntano.pinchbubble.R
import com.lntano.pinchbubble.data.AppLanguage
import com.lntano.pinchbubble.data.InstalledAppEntry
import com.lntano.pinchbubble.data.RestartResult
import com.lntano.pinchbubble.data.ServiceStatus
import com.lntano.pinchbubble.data.SystemUiProbeResult
import com.lntano.pinchbubble.data.SystemUiRestarter
import com.lntano.pinchbubble.data.ThemeMode
import com.lntano.pinchbubble.data.UiAppearance
import com.lntano.pinchbubble.data.UiPreferences
import com.lntano.pinchbubble.data.XposedServiceBridge
import com.lntano.pinchbubble.model.GestureConfig
import com.lntano.pinchbubble.ui.theme.BuiltInPalettes
import com.lntano.pinchbubble.ui.theme.tabularNumbers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val ExpressiveSpring = spring<Float>(
    dampingRatio = 0.62f,
    stiffness = 380f,
)

@Composable
fun MainScreen(
    appearance: UiAppearance,
    onAppearanceChange: (UiAppearance) -> Unit,
    onOpenAbout: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val serviceStatus by XposedServiceBridge.status.collectAsState()
    var config by remember { mutableStateOf(GestureConfig()) }
    var thresholdDraft by remember { mutableFloatStateOf(GestureConfig.DEFAULT_THRESHOLD_DP.toFloat()) }
    var probe by remember { mutableStateOf(SystemUiProbeResult()) }
    var probing by remember { mutableStateOf(false) }
    var restartingSystemUi by remember { mutableStateOf(false) }
    var restartDialogOpen by remember { mutableStateOf(false) }
    var excludedSheetOpen by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>?>(null) }
    var currentLanguage by remember { mutableStateOf(UiPreferences.readLanguage(context)) }
    val localHomePackage = remember(context) { UiPreferences.resolveDefaultLauncherPackage(context).orEmpty() }

    val msgPrefsUnavailable = stringResource(R.string.msg_prefs_unavailable)
    val msgScopeRequested = stringResource(R.string.msg_scope_requested)
    val msgScopeApproved = stringResource(R.string.msg_scope_approved)
    val msgLogsCopied = stringResource(R.string.msg_logs_copied)
    val msgLogsCleared = stringResource(R.string.msg_logs_cleared)
    val msgRestartSuccess = stringResource(R.string.msg_restart_success)
    val msgRestartNoRoot = stringResource(R.string.msg_restart_no_root)
    val msgRestartTimeout = stringResource(R.string.msg_restart_timeout)

    fun showNotice(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun refreshAll() {
        XposedServiceBridge.refreshServiceStatus()
        if (XposedServiceBridge.status.value.connected) {
            val loaded = XposedServiceBridge.readConfig(context)
            config = loaded
            thresholdDraft = loaded.thresholdDp.toFloat()
        }
        if (probing) return
        probing = true
        scope.launch {
            probe = XposedServiceBridge.probeSystemUi(context)
            probing = false
        }
    }

    fun triggerRestartSystemUi() {
        if (restartingSystemUi) return
        restartingSystemUi = true
        scope.launch {
            when (val result = SystemUiRestarter.restartSystemUi()) {
                RestartResult.Success -> {
                    restartingSystemUi = false
                    showNotice(msgRestartSuccess)
                    delay(13_500L)
                    refreshAll()
                }

                RestartResult.Timeout -> {
                    restartingSystemUi = false
                    showNotice(msgRestartTimeout)
                }

                is RestartResult.RootUnavailable -> {
                    restartingSystemUi = false
                    showNotice(msgRestartNoRoot)
                }

                is RestartResult.Failed -> {
                    restartingSystemUi = false
                    showNotice(context.getString(R.string.msg_restart_failed, result.detail))
                }
            }
        }
    }

    fun persistConfig(updated: GestureConfig) {
        val clean = updated.sanitized()
        config = clean
        thresholdDraft = clean.thresholdDp.toFloat()
        val saved = XposedServiceBridge.writeConfig(context, clean)
        if (!saved) {
            showNotice(msgPrefsUnavailable)
        }
    }

    LaunchedEffect(serviceStatus.connected) {
        if (serviceStatus.connected) {
            val loaded = XposedServiceBridge.readConfig(context)
            config = loaded
            thresholdDraft = loaded.thresholdDp.toFloat()
        }
        probe = XposedServiceBridge.probeSystemUi(context)
    }

    LaunchedEffect(excludedSheetOpen) {
        if (excludedSheetOpen && installedApps == null) {
            installedApps = UiPreferences.loadLaunchableApps(context)
        }
    }

    Scaffold(
        containerColor = scheme.surface,
        contentColor = scheme.onSurface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 8.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 页面顶栏
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = ::refreshAll,
                        enabled = !probing,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.action_refresh),
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 1. 运行状态卡
            item(key = "status_title") {
                SectionLabel(stringResource(R.string.status_section_title))
            }
            item(key = "status_card") {
                StatusCard(
                    serviceStatus = serviceStatus,
                    probe = probe,
                    fallbackHomePackage = localHomePackage,
                    restarting = restartingSystemUi,
                    onRequestScope = {
                        showNotice(msgScopeRequested)
                        XposedServiceBridge.requestSystemUiScope { approved, error ->
                            if (approved) {
                                showNotice(msgScopeApproved)
                            } else if (!error.isNullOrBlank()) {
                                showNotice(context.getString(R.string.msg_scope_failed, error))
                            }
                        }
                    },
                    onRestartSystemUiClick = { restartDialogOpen = true },
                )
            }

            // 2. 三指 / 四指手势控制卡
            item(key = "gesture_title") {
                SectionLabel(stringResource(R.string.gesture_section_title))
            }
            item(key = "gesture_card") {
                GestureControlCard(
                    config = config,
                    thresholdDraft = thresholdDraft,
                    controlsEnabled = serviceStatus.connected,
                    onEnabledChange = { persistConfig(config.copy(enabled = it)) },
                    onPinchChange = { persistConfig(config.copy(pinchToEnter = it)) },
                    onSpreadChange = { persistConfig(config.copy(spreadToExit = it)) },
                    onThresholdDraftChange = { thresholdDraft = it },
                    onThresholdCommit = {
                        val snapped = (
                            (thresholdDraft / GestureConfig.THRESHOLD_STEP_DP).roundToInt() *
                                GestureConfig.THRESHOLD_STEP_DP
                            ).coerceIn(
                            GestureConfig.MIN_THRESHOLD_DP,
                            GestureConfig.MAX_THRESHOLD_DP,
                        )
                        persistConfig(config.copy(thresholdDp = snapped))
                    },
                )
            }

            // 3. 防误触与排除列表卡
            item(key = "guard_title") {
                SectionLabel(stringResource(R.string.guard_section_title))
            }
            item(key = "guard_card") {
                GuardExclusionCard(
                    ignoreOnKeyguard = config.ignoreOnKeyguard,
                    excludedCount = config.excludedPackages.size,
                    controlsEnabled = serviceStatus.connected,
                    onIgnoreKeyguardChange = {
                        persistConfig(config.copy(ignoreOnKeyguard = it))
                    },
                    onOpenExcludedApps = { excludedSheetOpen = true },
                )
            }

            // 4. 精简运行日志卡
            item(key = "logs_title") {
                SectionLabel(stringResource(R.string.logs_section_title))
            }
            item(key = "logs_card") {
                LogsCard(
                    logs = probe.logs,
                    onCopy = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(
                            ClipData.newPlainText("PinchBubble Logs", probe.logs.joinToString("\n")),
                        )
                        showNotice(msgLogsCopied)
                    },
                    onClear = {
                        scope.launch {
                            XposedServiceBridge.clearSystemUiLogs(context)
                            probe = XposedServiceBridge.probeSystemUi(context)
                            showNotice(msgLogsCleared)
                        }
                    },
                )
            }

            // 5. 外观与语言卡
            item(key = "appearance_title") {
                SectionLabel(stringResource(R.string.appearance_section_title))
            }
            item(key = "appearance_card") {
                AppearanceCard(
                    appearance = appearance,
                    language = currentLanguage,
                    onThemeModeChange = { mode ->
                        onAppearanceChange(appearance.copy(themeMode = mode))
                    },
                    onLanguageChange = { lang ->
                        currentLanguage = lang
                        UiPreferences.applyLanguage(context, lang)
                    },
                    onDynamicColorChange = { enabled ->
                        onAppearanceChange(appearance.copy(dynamicColor = enabled))
                    },
                    onPaletteSelect = { index ->
                        onAppearanceChange(
                            appearance.copy(dynamicColor = false, paletteIndex = index),
                        )
                    },
                )
            }

            // 6. 关于入口卡
            item(key = "about_card") {
                AboutEntryCard(
                    onClick = onOpenAbout,
                    modifier = Modifier.navigationBarsPadding(),
                )
            }
        }
    }

    if (excludedSheetOpen) {
        ExcludedAppsSheet(
            installedApps = installedApps,
            excludedPackages = config.excludedPackages,
            onTogglePackage = { pkg, add ->
                val next = if (add) config.excludedPackages + pkg else config.excludedPackages - pkg
                persistConfig(config.copy(excludedPackages = next))
            },
            onAddManualPackage = { pkg ->
                persistConfig(config.copy(excludedPackages = config.excludedPackages + pkg))
            },
            onDismiss = { excludedSheetOpen = false },
        )
    }

    if (restartDialogOpen) {
        AlertDialog(
            onDismissRequest = { restartDialogOpen = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = scheme.surfaceContainerHigh,
            titleContentColor = scheme.onSurface,
            textContentColor = scheme.onSurfaceVariant,
            title = {
                Text(
                    text = stringResource(R.string.dialog_restart_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_restart_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            dismissButton = {
                TextButton(onClick = { restartDialogOpen = false }) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        restartDialogOpen = false
                        triggerRestartSystemUi()
                    },
                    shape = CircleShape,
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm_restart),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusCard(
    serviceStatus: ServiceStatus,
    probe: SystemUiProbeResult,
    fallbackHomePackage: String,
    restarting: Boolean,
    onRequestScope: () -> Unit,
    onRestartSystemUiClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isFullyActive = serviceStatus.connected && probe.responded && probe.monitorReady && !probe.queueStuck
    val badgeText = when {
        !serviceStatus.connected -> stringResource(R.string.status_inactive)
        !serviceStatus.systemUiInScope -> stringResource(R.string.status_scope_missing)
        !probe.responded -> stringResource(R.string.status_not_hooked)
        probe.queueStuck -> stringResource(R.string.status_queue_stuck_badge)
        else -> stringResource(R.string.status_active)
    }
    val badgeBg = when {
        probe.responded && probe.queueStuck -> scheme.errorContainer
        isFullyActive -> scheme.primaryContainer
        serviceStatus.connected -> scheme.tertiaryContainer
        else -> scheme.surfaceContainerHighest
    }
    val badgeFg = when {
        probe.responded && probe.queueStuck -> scheme.onErrorContainer
        isFullyActive -> scheme.onPrimaryContainer
        serviceStatus.connected -> scheme.onTertiaryContainer
        else -> scheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(dampingRatio = 0.62f, stiffness = 380f)),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (serviceStatus.connected) {
                            stringResource(
                                R.string.status_framework_line,
                                serviceStatus.frameworkName.ifBlank { "LSPosed" },
                                serviceStatus.apiVersion,
                            )
                        } else {
                            stringResource(R.string.status_inactive)
                        },
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = scheme.onSurface,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when {
                            !serviceStatus.connected -> stringResource(R.string.status_framework_disconnected)
                            probe.responded -> stringResource(R.string.status_systemui_ready, probe.installMs)
                            else -> stringResource(R.string.status_systemui_pending)
                        },
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = scheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeFg,
                        maxLines = 1,
                    )
                }
            }

            if (probe.responded) {
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusChip(
                        label = stringResource(
                            if (probe.controllerReady) {
                                R.string.status_chip_controller_ok
                            } else {
                                R.string.status_chip_controller_wait
                            },
                        ),
                        ready = probe.controllerReady,
                    )
                    StatusChip(
                        label = stringResource(
                            if (probe.monitorReady) {
                                R.string.status_chip_monitor_ok
                            } else {
                                R.string.status_chip_monitor_wait
                            },
                        ),
                        ready = probe.monitorReady,
                    )
                    StatusChip(
                        label = stringResource(
                            if (probe.configSynced) {
                                R.string.status_chip_config_ok
                            } else {
                                R.string.status_chip_config_wait
                            },
                        ),
                        ready = probe.configSynced,
                    )
                }
            }

            val homePkg = probe.homePackage.ifBlank { fallbackHomePackage }
            if (homePkg.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.status_home_package, homePkg),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = probe.responded && probe.queueStuck,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                val stalledSeconds = (probe.queueBusyMs / 1_000L).coerceAtLeast(1L)
                val pendingCount = probe.pendingTransitions.coerceAtLeast(1)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.errorContainer,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.status_queue_stuck_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onErrorContainer,
                        )
                        Text(
                            text = stringResource(
                                R.string.status_queue_stuck_desc,
                                pendingCount,
                                stalledSeconds,
                            ),
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = scheme.onErrorContainer,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onRestartSystemUiClick,
                    enabled = !restarting,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    if (restarting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_restart),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (restarting) {
                                R.string.action_restarting_systemui
                            } else {
                                R.string.action_restart_systemui
                            },
                        ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                if (serviceStatus.connected && !serviceStatus.systemUiInScope) {
                    FilledTonalButton(
                        onClick = onRequestScope,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_request_scope),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(label: String, ready: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (ready) scheme.secondaryContainer else scheme.surfaceContainerHigh,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (ready) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun GestureControlCard(
    config: GestureConfig,
    thresholdDraft: Float,
    controlsEnabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onPinchChange: (Boolean) -> Unit,
    onSpreadChange: (Boolean) -> Unit,
    onThresholdDraftChange: (Float) -> Unit,
    onThresholdCommit: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val subEnabled = controlsEnabled && config.enabled
    val displayDp = (
        (thresholdDraft / GestureConfig.THRESHOLD_STEP_DP).roundToInt() *
            GestureConfig.THRESHOLD_STEP_DP
        ).coerceIn(GestureConfig.MIN_THRESHOLD_DP, GestureConfig.MAX_THRESHOLD_DP)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            SwitchRow(
                title = stringResource(R.string.gesture_master_title),
                subtitle = stringResource(R.string.gesture_master_subtitle),
                checked = config.enabled,
                enabled = controlsEnabled,
                onCheckedChange = onEnabledChange,
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = scheme.surfaceContainerHigh,
            )

            SwitchRow(
                title = stringResource(R.string.gesture_pinch_title),
                subtitle = stringResource(R.string.gesture_pinch_subtitle),
                checked = config.pinchToEnter,
                enabled = subEnabled,
                onCheckedChange = onPinchChange,
            )

            Spacer(Modifier.height(12.dp))

            SwitchRow(
                title = stringResource(R.string.gesture_spread_title),
                subtitle = stringResource(R.string.gesture_spread_subtitle),
                checked = config.spreadToExit,
                enabled = subEnabled,
                onCheckedChange = onSpreadChange,
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = scheme.surfaceContainerHigh,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.gesture_threshold_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (subEnabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.42f),
                    )
                    Text(
                        text = stringResource(R.string.gesture_threshold_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (subEnabled) {
                            scheme.onSurfaceVariant
                        } else {
                            scheme.onSurfaceVariant.copy(alpha = 0.42f)
                        },
                    )
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (subEnabled) scheme.primaryContainer else scheme.surfaceContainerHigh,
                        )
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = stringResource(R.string.gesture_threshold_value, displayDp),
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = if (subEnabled) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    )
                }
            }

            Slider(
                value = thresholdDraft.coerceIn(
                    GestureConfig.MIN_THRESHOLD_DP.toFloat(),
                    GestureConfig.MAX_THRESHOLD_DP.toFloat(),
                ),
                onValueChange = onThresholdDraftChange,
                onValueChangeFinished = onThresholdCommit,
                enabled = subEnabled,
                valueRange = GestureConfig.MIN_THRESHOLD_DP.toFloat()..GestureConfig.MAX_THRESHOLD_DP.toFloat(),
                steps = (GestureConfig.MAX_THRESHOLD_DP - GestureConfig.MIN_THRESHOLD_DP) /
                    GestureConfig.THRESHOLD_STEP_DP - 1,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(
                        R.string.gesture_threshold_hint_sensitive,
                        GestureConfig.MIN_THRESHOLD_DP,
                    ),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(
                        R.string.gesture_threshold_hint_strict,
                        GestureConfig.MAX_THRESHOLD_DP,
                    ),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GuardExclusionCard(
    ignoreOnKeyguard: Boolean,
    excludedCount: Int,
    controlsEnabled: Boolean,
    onIgnoreKeyguardChange: (Boolean) -> Unit,
    onOpenExcludedApps: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                SwitchRow(
                    title = stringResource(R.string.guard_keyguard_title),
                    subtitle = stringResource(R.string.guard_keyguard_subtitle),
                    checked = ignoreOnKeyguard,
                    enabled = controlsEnabled,
                    onCheckedChange = onIgnoreKeyguardChange,
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                color = scheme.surfaceContainerHigh,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onOpenExcludedApps)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.guard_excluded_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (excludedCount == 0) {
                            stringResource(R.string.guard_excluded_summary_empty)
                        } else {
                            stringResource(R.string.guard_excluded_summary_count, excludedCount)
                        },
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = scheme.onSurfaceVariant,
                    )
                }
                if (excludedCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(scheme.secondaryContainer)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.excluded_badge_count, excludedCount),
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = scheme.onSecondaryContainer,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun LogsCard(
    logs: List<String>,
    onCopy: () -> Unit,
    onClear: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.logs_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.logs_count, logs.size),
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerHigh)
                    .padding(14.dp),
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.logs_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = logs.takeLast(12).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = scheme.onSurface,
                    )
                }
            }

            if (logs.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    FilledTonalButton(
                        onClick = onCopy,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_copy),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.logs_copy),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    FilledTonalButton(
                        onClick = onClear,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_clear_all),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.logs_clear),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceCard(
    appearance: UiAppearance,
    language: AppLanguage,
    onThemeModeChange: (ThemeMode) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onPaletteSelect: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.theme_mode_title),
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            TonalSegmentedSelector(
                options = listOf(
                    ThemeMode.SYSTEM to stringResource(R.string.theme_mode_system),
                    ThemeMode.LIGHT to stringResource(R.string.theme_mode_light),
                    ThemeMode.DARK to stringResource(R.string.theme_mode_dark),
                ),
                selected = appearance.themeMode,
                onSelect = onThemeModeChange,
            )

            Spacer(Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.language_title),
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            TonalSegmentedSelector(
                options = listOf(
                    AppLanguage.SYSTEM to stringResource(R.string.language_system),
                    AppLanguage.ZH_CN to stringResource(R.string.language_zh),
                    AppLanguage.EN to stringResource(R.string.language_en),
                ),
                selected = language,
                onSelect = onLanguageChange,
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = scheme.surfaceContainerHigh,
            )

            SwitchRow(
                title = stringResource(R.string.dynamic_color_title),
                subtitle = stringResource(R.string.dynamic_color_subtitle),
                checked = appearance.dynamicColor,
                enabled = true,
                onCheckedChange = onDynamicColorChange,
            )

            Spacer(Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.accent_palette_title),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BuiltInPalettes.forEachIndexed { index, palette ->
                    val selected = !appearance.dynamicColor && appearance.paletteIndex == index
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 1f,
                        animationSpec = ExpressiveSpring,
                        label = "swatchScale",
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .scale(scale)
                            .clip(CircleShape)
                            .background(
                                if (selected) {
                                    palette.swatch.copy(alpha = 0.24f)
                                } else {
                                    Color.Transparent
                                },
                            )
                            .clickable(role = Role.RadioButton) { onPaletteSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(palette.swatch),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = selected,
                                enter = fadeIn(spring(stiffness = Spring.StiffnessMedium)),
                                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> TonalSegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) scheme.primaryContainer else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun AboutEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_info),
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = stringResource(R.string.about_entry_title, stringResource(R.string.app_name)),
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val titleColor = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.42f)
    val subtitleColor = if (enabled) {
        scheme.onSurfaceVariant
    } else {
        scheme.onSurfaceVariant.copy(alpha = 0.42f)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = titleColor,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}
