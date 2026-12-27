package com.lntano.pinchbubble.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lntano.pinchbubble.R
import com.lntano.pinchbubble.data.AppIconCache
import com.lntano.pinchbubble.data.InstalledAppEntry
import com.lntano.pinchbubble.data.UiPreferences
import com.lntano.pinchbubble.model.FilterMode
import com.lntano.pinchbubble.model.GestureConfig
import com.lntano.pinchbubble.ui.theme.tabularNumbers

private enum class AppFilterTab {
    ALL,
    SELECTED,
    GAMES,
    SYSTEM,
}

private val FilterSpring = spring<Color>(
    dampingRatio = 0.75f,
    stiffness = 420f,
)

@Composable
fun AppFilterScreen(
    config: GestureConfig,
    onConfigChange: (GestureConfig) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme

    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableStateOf(AppFilterTab.ALL) }
    var manualDialogOpen by rememberSaveable { mutableStateOf(false) }

    val uninstalledLabel = stringResource(R.string.excluded_uninstalled_label)
    val activePackages = config.activeFilterPackages

    LaunchedEffect(context) {
        installedApps = UiPreferences.loadLaunchableApps(context)
    }

    fun updateActivePackages(nextSet: Set<String>) {
        val updated = when (config.filterMode) {
            FilterMode.BLACKLIST -> config.copy(blacklistPackages = nextSet)
            FilterMode.WHITELIST -> config.copy(whitelistPackages = nextSet)
        }
        onConfigChange(updated)
    }

    fun togglePackage(packageName: String, checked: Boolean) {
        val next = if (checked) activePackages + packageName else activePackages - packageName
        updateActivePackages(next)
    }

    // 合并已安装应用与当前名单内的未安装/手动包名，已勾选项置顶，其次按应用名排序
    val mergedEntries = remember(installedApps, activePackages, uninstalledLabel) {
        val byPackage = LinkedHashMap<String, InstalledAppEntry>()
        installedApps.orEmpty().forEach { app ->
            byPackage[app.packageName] = app
        }
        activePackages.forEach { pkg ->
            if (!byPackage.containsKey(pkg)) {
                byPackage[pkg] = InstalledAppEntry(
                    packageName = pkg,
                    label = uninstalledLabel,
                    isGame = false,
                    isSystemApp = false,
                    installed = false,
                )
            }
        }
        byPackage.values.sortedWith(
            compareByDescending<InstalledAppEntry> { it.packageName in activePackages }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
                .thenBy { it.packageName },
        )
    }

    val filteredEntries = remember(mergedEntries, searchQuery, selectedTab, activePackages) {
        val q = searchQuery.trim()
        mergedEntries.filter { entry ->
            val tabMatches = when (selectedTab) {
                AppFilterTab.ALL -> true
                AppFilterTab.SELECTED -> entry.packageName in activePackages
                AppFilterTab.GAMES -> entry.isGame
                AppFilterTab.SYSTEM -> entry.isSystemApp
            }
            if (!tabMatches) return@filter false
            q.isEmpty() ||
                entry.label.contains(q, ignoreCase = true) ||
                entry.packageName.contains(q, ignoreCase = true)
        }
    }

    val tabCounts = remember(mergedEntries, activePackages) {
        var selected = 0
        var games = 0
        var system = 0
        for (entry in mergedEntries) {
            if (entry.packageName in activePackages) selected++
            if (entry.isGame) games++
            if (entry.isSystemApp) system++
        }
        mapOf(
            AppFilterTab.ALL to mergedEntries.size,
            AppFilterTab.SELECTED to selected,
            AppFilterTab.GAMES to games,
            AppFilterTab.SYSTEM to system,
        )
    }

    val borderlessColors = TextFieldDefaults.colors(
        focusedContainerColor = scheme.surfaceContainerHigh,
        unfocusedContainerColor = scheme.surfaceContainerHigh,
        disabledContainerColor = scheme.surfaceContainerHigh,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
    )

    // 根容器必须包裹 Surface，保证深浅色与预测性返回拖动时实色不透明
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = scheme.surface,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // 顶部简洁栏：返回 + 标题 + 手动添加包名按钮
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.about_back),
                        tint = scheme.onSurface,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.app_filter_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { manualDialogOpen = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = stringResource(R.string.app_filter_manual_title),
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }

            // 模式切换卡：黑名单 / 白名单 两段式胶囊 + 动态说明与实时计数
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(24.dp),
                color = scheme.surfaceContainerLow,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilterModeToggle(
                        selectedMode = config.filterMode,
                        onSelectMode = { mode ->
                            if (mode != config.filterMode) {
                                onConfigChange(config.copy(filterMode = mode))
                            }
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (config.filterMode == FilterMode.BLACKLIST) {
                                    R.string.app_filter_desc_blacklist
                                } else {
                                    R.string.app_filter_desc_whitelist
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(scheme.secondaryContainer)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.app_filter_selected_count,
                                    activePackages.size,
                                ),
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = scheme.onSecondaryContainer,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 无边框填充式搜索框
            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.excluded_search_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                colors = borderlessColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            )

            Spacer(Modifier.height(10.dp))

            // 筛选胶囊行：全部 / 已选 / 游戏 / 系统应用
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterTabChip(
                    label = stringResource(R.string.app_filter_chip_all),
                    count = tabCounts[AppFilterTab.ALL] ?: 0,
                    selected = selectedTab == AppFilterTab.ALL,
                    onClick = { selectedTab = AppFilterTab.ALL },
                )
                FilterTabChip(
                    label = stringResource(R.string.app_filter_chip_selected),
                    count = tabCounts[AppFilterTab.SELECTED] ?: 0,
                    selected = selectedTab == AppFilterTab.SELECTED,
                    onClick = { selectedTab = AppFilterTab.SELECTED },
                )
                FilterTabChip(
                    label = stringResource(R.string.app_filter_chip_games),
                    count = tabCounts[AppFilterTab.GAMES] ?: 0,
                    selected = selectedTab == AppFilterTab.GAMES,
                    onClick = { selectedTab = AppFilterTab.GAMES },
                )
                FilterTabChip(
                    label = stringResource(R.string.app_filter_chip_system),
                    count = tabCounts[AppFilterTab.SYSTEM] ?: 0,
                    selected = selectedTab == AppFilterTab.SYSTEM,
                    onClick = { selectedTab = AppFilterTab.SYSTEM },
                )
            }

            Spacer(Modifier.height(8.dp))

            // 快捷操作行：显示当前命中数量 + 一键全选/清空当前筛选结果
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.app_filter_visible_count, filteredEntries.size),
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val visiblePkgs = filteredEntries.map { it.packageName }
                        if (visiblePkgs.isNotEmpty()) {
                            updateActivePackages(activePackages + visiblePkgs)
                        }
                    },
                    enabled = filteredEntries.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_filter_select_all_current),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                TextButton(
                    onClick = {
                        val visiblePkgs = filteredEntries.map { it.packageName }.toSet()
                        if (visiblePkgs.isNotEmpty()) {
                            updateActivePackages(activePackages - visiblePkgs)
                        }
                    },
                    enabled = filteredEntries.any { it.packageName in activePackages },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_filter_clear_current),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            // 应用列表：强稳定 key + contentType + 图标限流异步懒加载
            when {
                installedApps == null -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(strokeWidth = 3.dp)
                    }
                }

                filteredEntries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.excluded_empty_search),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(
                            items = filteredEntries,
                            key = { it.packageName },
                            contentType = { "app_item" },
                        ) { entry ->
                            AppFilterRow(
                                entry = entry,
                                checked = entry.packageName in activePackages,
                                onCheckedChange = { checked ->
                                    togglePackage(entry.packageName, checked)
                                },
                            )
                        }
                        item(key = "nav_spacer", contentType = "spacer") {
                            Spacer(Modifier.navigationBarsPadding())
                        }
                    }
                }
            }
        }
    }

    if (manualDialogOpen) {
        ManualPackageDialog(
            modeLabel = stringResource(
                if (config.filterMode == FilterMode.BLACKLIST) {
                    R.string.app_filter_mode_blacklist
                } else {
                    R.string.app_filter_mode_whitelist
                },
            ),
            onAdd = { pkg ->
                updateActivePackages(activePackages + pkg)
                manualDialogOpen = false
            },
            onDismiss = { manualDialogOpen = false },
        )
    }
}

@Composable
private fun FilterModeToggle(
    selectedMode: FilterMode,
    onSelectMode: (FilterMode) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(scheme.surfaceContainerHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val options = listOf(
            FilterMode.BLACKLIST to R.string.app_filter_mode_blacklist_chip,
            FilterMode.WHITELIST to R.string.app_filter_mode_whitelist_chip,
        )
        for ((mode, labelRes) in options) {
            val selected = selectedMode == mode
            val bg by animateColorAsState(
                targetValue = if (selected) scheme.primaryContainer else Color.Transparent,
                animationSpec = FilterSpring,
                label = "filterModeBg",
            )
            val fg by animateColorAsState(
                targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                animationSpec = FilterSpring,
                label = "filterModeFg",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable(role = Role.RadioButton) { onSelectMode(mode) }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FilterTabChip(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        animationSpec = FilterSpring,
        label = "filterTabBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        animationSpec = FilterSpring,
        label = "filterTabFg",
    )
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
            color = fg.copy(alpha = 0.8f),
            maxLines = 1,
        )
    }
}

@Composable
private fun AppFilterRow(
    entry: InstalledAppEntry,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val iconSizePx = with(LocalDensity.current) { 40.dp.roundToPx() }
    var iconBitmap by remember(entry.packageName) {
        mutableStateOf(AppIconCache.peek(entry.packageName))
    }

    LaunchedEffect(entry.packageName, entry.installed) {
        if (entry.installed && iconBitmap == null) {
            iconBitmap = AppIconCache.load(context, entry.packageName, iconSizePx)
        }
    }

    val rowBg by animateColorAsState(
        targetValue = if (checked) scheme.secondaryContainer.copy(alpha = 0.45f) else Color.Transparent,
        animationSpec = FilterSpring,
        label = "appRowBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(rowBg)
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = iconBitmap
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = entry.label,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_apps),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (entry.isGame) {
                    AppTagBadge(
                        label = stringResource(R.string.app_filter_badge_game),
                        containerColor = scheme.tertiaryContainer,
                        contentColor = scheme.onTertiaryContainer,
                    )
                } else if (entry.isSystemApp) {
                    AppTagBadge(
                        label = stringResource(R.string.app_filter_badge_system),
                        containerColor = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = entry.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Checkbox(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@Composable
private fun AppTagBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun ManualPackageDialog(
    modeLabel: String,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var input by rememberSaveable { mutableStateOf("") }

    fun submit() {
        val pkg = input.trim()
        if (pkg.isNotEmpty()) {
            onAdd(pkg)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = scheme.surfaceContainerHigh,
        titleContentColor = scheme.onSurface,
        textContentColor = scheme.onSurfaceVariant,
        title = {
            Text(
                text = stringResource(R.string.app_filter_manual_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.app_filter_manual_desc, modeLabel),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.excluded_manual_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = scheme.surfaceContainerHighest,
                        unfocusedContainerColor = scheme.surfaceContainerHighest,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = ::submit,
                enabled = input.trim().isNotEmpty(),
                shape = CircleShape,
            ) {
                Text(
                    text = stringResource(R.string.excluded_manual_add),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
    )
}
