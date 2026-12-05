package com.star.schedule.feature.settings.presentation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.R
import com.star.schedule.core.common.Constants
import com.star.schedule.core.designsystem.color.successColors
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.OpticalIconSlot
import com.star.schedule.core.designsystem.component.AppMenu
import com.star.schedule.core.designsystem.component.MenuEntry
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.PageTopBar
import com.star.schedule.core.designsystem.component.rememberAnimatedSegmentedShapes
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.ai.domain.AiRetryPolicy
import com.star.schedule.feature.settings.domain.AiModelCatalog
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import java.text.NumberFormat

@Composable
fun AiSettingsRoute(
    viewModel: AiSettingsViewModel,
    onBack: () -> Unit,
    onNewProvider: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val connectivityTest by viewModel.connectivityTest.collectAsStateWithLifecycle()
    AiSettingsScreen(
        state = state,
        usage = usage,
        connectivityTest = connectivityTest,
        onBack = onBack,
        onSelectProvider = viewModel::selectProvider,
        onSelectModel = viewModel::selectModel,
        onSelectReasoningEffort = viewModel::selectReasoningEffort,
        onSelectMaxRetries = viewModel::selectMaxRetries,
        onRefreshModels = viewModel::refreshModels,
        onRefreshUsage = viewModel::refreshUsage,
        onTestConnectivity = viewModel::testConnectivity,
        onNewProvider = onNewProvider,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AiSettingsScreen(
    state: AiSettingsUiState,
    usage: AiUsageUiState,
    connectivityTest: AiConnectivityTestUiState,
    onBack: () -> Unit,
    onSelectProvider: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectReasoningEffort: (AiReasoningEffort?) -> Unit,
    onSelectMaxRetries: (Int) -> Unit,
    onRefreshModels: () -> Unit,
    onRefreshUsage: () -> Unit,
    onTestConnectivity: () -> Unit,
    onNewProvider: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navigationBarInset = navigationBarBottomInset()
    val animationsEnabled = rememberAnimationsEnabled()
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    // 进页面时模型/额度这两行会从「无」变成有数据，那一帧不该播展开动画——只有用户自己改服务商才播
    var userSwitchedProvider by remember { mutableStateOf(false) }

    val selectedName = when (state.effectiveProviderId) {
        Constants.AI_PROVIDER_CLOUD -> stringResource(R.string.ai_provider_cloud)
        else -> stringResource(R.string.ai_provider_none_hint)
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PageTopBar(
                title = stringResource(R.string.ai_settings_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .align(Alignment.TopCenter)
                    .consumeWindowInsets(innerPadding),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                    top = innerPadding.calculateTopPadding() + PageContentTopSpacing,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp + navigationBarInset,
                ),
            ) {
                item {
                    SettingsSectionTitle(
                        resId = R.string.ai_section_provider,
                        topPadding = 0.dp,
                    )
                }
                item(key = "ai_provider") {
                    // 额度跟着服务商同进同出，所以服务商行只可能是 1/1（无云端详情）或 0/2（带额度行）；
                    // SettingsListItem 内部通过 rememberAnimatedSegmentedShapes 平滑过渡下侧大小圆角。
                    val positions = aiSettingsRows(state.hasCloudDetails)
                        .positions()
                        .associateBy { it.row }
                    val providerPosition = positions.getValue(AiSettingsRow.Provider)

                    SettingsGroup {
                        SettingsListItem(
                            title = stringResource(R.string.ai_provider_row_title),
                            supporting = selectedName,
                            onClick = { menuExpanded = true },
                            shapeIndex = providerPosition.index,
                            shapeCount = providerPosition.count,
                            leading = { OpticalIconSlot(Icons.Rounded.Cloud) },
                            trailing = {
                                // 菜单以这个图标为锚点展开，所以图标与菜单必须同一层；
                                // 图标本身不接点击，展开由整行的 onClick 触发
                                Box {
                                    OpticalIcon(
                                        imageVector = Icons.Rounded.UnfoldMore,
                                        contentDescription = stringResource(
                                            R.string.ai_provider_menu,
                                        ),
                                    )
                                    ProviderMenu(
                                        expanded = menuExpanded,
                                        cloudEnabled = state.cloudEnabled,
                                        selectedProviderId = state.effectiveProviderId,
                                        onDismiss = { menuExpanded = false },
                                        onSelectProvider = { providerId ->
                                            userSwitchedProvider = true
                                            onSelectProvider(providerId)
                                        },
                                        onNewProvider = onNewProvider,
                                    )
                                }
                            },
                        )
                    }
                }
                item(key = "ai_cloud_details") {
                    // 额度行与模型分组放进同一个 AnimatedVisibility(expandFrom = Top)：
                    // 内部坐标恒定静止在 y = 0，仅底部裁剪线自顶向下揭开，
                    // 避免上方额度行逐像素取整推挤下方模型分组造成文字横笔画频闪。
                    AnimatedVisibility(
                        visible = state.hasCloudDetails,
                        enter = cloudDetailsEnter(
                            userSwitchedProvider = userSwitchedProvider,
                            animationsEnabled = animationsEnabled,
                        ),
                        exit = cloudDetailsExit(animationsEnabled = animationsEnabled),
                    ) {
                        Column {
                            Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
                            SettingsGroup {
                                QuotaRow(
                                    usage = usage,
                                    shapeIndex = 1,
                                    shapeCount = 2,
                                    onRetry = onRefreshUsage,
                                )
                            }
                            SettingsSectionTitle(
                                resId = R.string.ai_section_model,
                                topPadding = 24.dp,
                            )
                            SettingsGroup {
                                // 本组行数恒定 4（模型、思考强度、失败自动重试与连通性测试同进同出），
                                // 直接写字面量而不是像服务商组那样按可见行算位置
                                ModelRow(
                                    state = state,
                                    shapeIndex = 0,
                                    shapeCount = 4,
                                    onSelectModel = onSelectModel,
                                    onRefreshModels = onRefreshModels,
                                )
                                ReasoningRow(
                                    state = state,
                                    shapeIndex = 1,
                                    shapeCount = 4,
                                    onSelectReasoningEffort = onSelectReasoningEffort,
                                )
                                RetryCountRow(
                                    maxRetries = state.maxRetries,
                                    shapeIndex = 2,
                                    shapeCount = 4,
                                    onSelectMaxRetries = onSelectMaxRetries,
                                )
                                ConnectivityTestRow(
                                    state = state,
                                    testState = connectivityTest,
                                    shapeIndex = 3,
                                    shapeCount = 4,
                                    onTest = onTestConnectivity,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 模型行：和服务商一样用菜单选，只是可选集合来自服务端。
 *
 * 拉取失败时点整行等于重试——比弹一个空菜单更符合直觉。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelRow(
    state: AiSettingsUiState,
    shapeIndex: Int,
    shapeCount: Int,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val models = state.models
    val menuAvailable = models is AiModelUiState.Ready

    val onClick: (() -> Unit)? = when (models) {
        AiModelUiState.Hidden, AiModelUiState.Loading -> null
        AiModelUiState.Unavailable -> onRefreshModels
        is AiModelUiState.Ready -> {
            { expanded = true }
        }
    }

    SettingsListItem(
        title = stringResource(R.string.ai_model_row_title),
        supporting = modelSupportingText(state),
        enabled = onClick != null,
        onClick = onClick,
        shapeIndex = shapeIndex,
        shapeCount = shapeCount,
        leading = { OpticalIconSlot(Icons.Rounded.Memory) },
        trailing = {
            // 纯图标只作指示，展开菜单走整行点击
            Box {
                OpticalIcon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = stringResource(R.string.ai_model_menu),
                )
                if (menuAvailable) {
                    ModelMenu(
                        expanded = expanded,
                        catalog = (models as AiModelUiState.Ready).catalog,
                        selectedAlias = state.selectedModelAlias,
                        onDismiss = { expanded = false },
                        onSelectModel = { alias ->
                            expanded = false
                            onSelectModel(alias)
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun modelSupportingText(state: AiSettingsUiState): String = when (val models = state.models) {
    AiModelUiState.Hidden, AiModelUiState.Loading -> stringResource(R.string.ai_model_loading)
    AiModelUiState.Unavailable -> stringResource(R.string.ai_model_unavailable)
    is AiModelUiState.Ready -> {
        val effective = state.effectiveModel
        when {
            models.catalog.isEmpty -> stringResource(R.string.ai_model_empty)
            // 跟随默认时把服务端实际的模型名放进括号，用户才知道不选具体模型会用哪个
            state.selectedModelAlias == null && effective != null -> stringResource(
                R.string.ai_model_follow_default_named,
                effective.displayName,
            )
            effective != null -> effective.displayName
            else -> stringResource(R.string.ai_model_follow_default)
        }
    }
}

/**
 * 思考强度行：与模型行同构，只是可选集合来自当前模型的能力。
 *
 * 模型不提供档位时（固定思考 / 不支持 / 尚未检测）本行照样显示但禁用，
 * supporting 直接写原因——比弹一个只有一项的空菜单更有用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReasoningRow(
    state: AiSettingsUiState,
    shapeIndex: Int,
    shapeCount: Int,
    onSelectReasoningEffort: (AiReasoningEffort?) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val adjustable = state.reasoningAvailability == AiReasoningAvailability.Adjustable
    val reasoning = state.effectiveReasoning

    SettingsListItem(
        title = stringResource(R.string.ai_reasoning_row_title),
        supporting = reasoningSupportingText(state),
        enabled = adjustable,
        onClick = if (adjustable) {
            { expanded = true }
        } else {
            null
        },
        shapeIndex = shapeIndex,
        shapeCount = shapeCount,
        leading = { OpticalIconSlot(Icons.Rounded.Psychology) },
        trailing = {
            // 纯图标只作指示，展开菜单走整行点击
            Box {
                OpticalIcon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = stringResource(R.string.ai_reasoning_menu),
                )
                if (adjustable && reasoning != null) {
                    ReasoningMenu(
                        expanded = expanded,
                        efforts = reasoning.efforts,
                        defaultEffort = state.effectiveDefaultReasoningEffort,
                        selected = state.effectiveReasoningEffort,
                        onDismiss = { expanded = false },
                        onSelectReasoningEffort = { effort ->
                            expanded = false
                            onSelectReasoningEffort(effort)
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun reasoningSupportingText(state: AiSettingsUiState): String {
    val availability = state.reasoningAvailability
    if (availability != AiReasoningAvailability.Adjustable) {
        return stringResource(availability.supportingRes)
    }
    state.effectiveReasoningEffort?.let { return stringResource(it.labelRes) }
    val default = state.effectiveDefaultReasoningEffort
        ?: return stringResource(R.string.ai_reasoning_follow_default)
    return stringResource(R.string.ai_reasoning_follow_default_named, stringResource(default.labelRes))
}

/**
 * 思考强度菜单：首项「跟随模型默认」括号里带该模型的实际默认档位。
 *
 * 与模型菜单首项不带名字是有意的：档位只有两三个字，而「跟随」的核心信息就是它等于哪档；
 * 模型名很长，加括号会把菜单撑宽，且下面紧接着就有同名项。
 */
@Composable
private fun ReasoningMenu(
    expanded: Boolean,
    efforts: List<AiReasoningEffort>,
    defaultEffort: AiReasoningEffort?,
    selected: AiReasoningEffort?,
    onDismiss: () -> Unit,
    onSelectReasoningEffort: (AiReasoningEffort?) -> Unit,
) {
    val followLabel = if (defaultEffort != null) {
        stringResource(
            R.string.ai_reasoning_follow_default_named,
            stringResource(defaultEffort.labelRes),
        )
    } else {
        stringResource(R.string.ai_reasoning_follow_default)
    }

    val entries = buildList {
        add(
            MenuEntry(
                label = followLabel,
                selected = selected == null,
                onClick = {
                    onDismiss()
                    onSelectReasoningEffort(null)
                },
            ),
        )
        efforts.forEach { effort ->
            add(
                MenuEntry(
                    label = stringResource(effort.labelRes),
                    selected = effort == selected,
                    onClick = {
                        onDismiss()
                        onSelectReasoningEffort(effort)
                    },
                ),
            )
        }
    }

    AppMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        groups = listOf(entries),
    )
}

/**
 * 模型菜单：首项「跟随服务端默认」，其余为后台已启用的模型。
 *
 * 只显示名字、不拼厂商——后台约定 alias 全局唯一，同名冲突不会发生。
 */
@Composable
private fun ModelMenu(
    expanded: Boolean,
    catalog: AiModelCatalog,
    selectedAlias: String?,
    onDismiss: () -> Unit,
    onSelectModel: (String) -> Unit,
) {
    val followDefaultLabel = stringResource(R.string.ai_model_follow_default)
    val entries = buildList {
        add(
            MenuEntry(
                label = followDefaultLabel,
                selected = selectedAlias == null,
                onClick = {
                    onDismiss()
                    onSelectModel("")
                },
            ),
        )
        catalog.models.forEach { model ->
            add(
                MenuEntry(
                    label = model.displayName,
                    selected = model.alias == selectedAlias,
                    onClick = {
                        onDismiss()
                        onSelectModel(model.alias)
                    },
                ),
            )
        }
    }

    AppMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        groups = listOf(entries),
    )
}

/**
 * 失败自动重试行：提供预设档位（不自动重试 / 1 / 3 / 5 / 10 次）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RetryCountRow(
    maxRetries: Int,
    shapeIndex: Int,
    shapeCount: Int,
    onSelectMaxRetries: (Int) -> Unit,
) {
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    val clampedCount = AiRetryPolicy.normalizeMaxRetries(maxRetries)

    SettingsListItem(
        title = stringResource(R.string.ai_retry_row_title),
        supporting = retryCountLabel(clampedCount),
        onClick = { menuExpanded = true },
        shapeIndex = shapeIndex,
        shapeCount = shapeCount,
        leading = { OpticalIconSlot(Icons.Rounded.Replay) },
        trailing = {
            Box {
                OpticalIcon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = stringResource(R.string.ai_retry_menu),
                )
                RetryCountMenu(
                    expanded = menuExpanded,
                    current = clampedCount,
                    onDismiss = { menuExpanded = false },
                    onSelect = { count ->
                        menuExpanded = false
                        onSelectMaxRetries(count)
                    },
                )
            }
        },
    )
}

@Composable
private fun retryCountLabel(count: Int): String = when (count) {
    0 -> stringResource(R.string.ai_retry_off)
    1 -> stringResource(R.string.ai_retry_count_one)
    else -> stringResource(R.string.ai_retry_count_many, count)
}

@Composable
private fun RetryCountMenu(
    expanded: Boolean,
    current: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val entries = buildList {
        AiRetryPolicy.PRESET_COUNTS.forEach { preset ->
            add(
                MenuEntry(
                    label = retryCountLabel(preset),
                    selected = current == preset,
                    onClick = { onSelect(preset) },
                ),
            )
        }
        if (current !in AiRetryPolicy.PRESET_COUNTS) {
            add(
                MenuEntry(
                    label = retryCountLabel(current),
                    selected = true,
                    onClick = onDismiss,
                ),
            )
        }
    }

    AppMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        groups = listOf(entries),
    )
}

/**
 * 连通性测试行：沿用 M3E 分段圆角与 `LoadingIndicator`、语义徽章和 `motionScheme` 过渡。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectivityTestRow(
    state: AiSettingsUiState,
    testState: AiConnectivityTestUiState,
    shapeIndex: Int,
    shapeCount: Int,
    onTest: () -> Unit,
) {
    val modelsEmpty = state.models is AiModelUiState.Ready && state.models.catalog.isEmpty
    val rowEnabled = state.canTestConnectivity
    val isTesting = testState == AiConnectivityTestUiState.Testing
    val success = successColors()

    val supportingText = when {
        modelsEmpty -> stringResource(R.string.ai_model_empty)
        testState is AiConnectivityTestUiState.Idle -> stringResource(R.string.ai_connectivity_test_idle)
        testState is AiConnectivityTestUiState.Testing -> stringResource(R.string.ai_connectivity_test_testing)
        testState is AiConnectivityTestUiState.Success -> if (testState.reply.isEmpty()) {
            stringResource(R.string.ai_connectivity_test_success_no_reply, testState.latencyMillis)
        } else {
            stringResource(
                R.string.ai_connectivity_test_success,
                testState.latencyMillis,
                testState.reply,
            )
        }
        testState is AiConnectivityTestUiState.Failed ->
            stringResource(R.string.ai_connectivity_test_failed, testState.message)
        else -> stringResource(R.string.ai_connectivity_test_idle)
    }

    val supportingColor = when {
        !rowEnabled && !isTesting -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        modelsEmpty -> MaterialTheme.colorScheme.onSurfaceVariant
        testState is AiConnectivityTestUiState.Success -> success.container
        testState is AiConnectivityTestUiState.Failed -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val fadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scaleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    val leadingSlot: @Composable () -> Unit = {
        OpticalIconSlot(Icons.Rounded.NetworkCheck)
    }
    val titleSlot: @Composable () -> Unit = {
        Text(stringResource(R.string.ai_connectivity_test_title))
    }
    val supportingSlot: @Composable () -> Unit = {
        Text(
            text = supportingText,
            color = supportingColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val trailingSlot: @Composable () -> Unit = {
        AnimatedContent(
            targetState = testState,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(fadeSpec) + scaleIn(scaleSpec, initialScale = 0.8f))
                    .togetherWith(fadeOut(fadeSpec) + scaleOut(scaleSpec, targetScale = 0.8f))
            },
            label = "ai_connectivity_trailing",
        ) { target ->
            Box(
                modifier = Modifier.size(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                when (target) {
                    AiConnectivityTestUiState.Idle -> OpticalIcon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.ai_connectivity_test_action),
                        tint = if (rowEnabled) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                    )

                    AiConnectivityTestUiState.Testing -> LoadingIndicator(
                        modifier = Modifier.size(24.dp),
                    )

                    is AiConnectivityTestUiState.Success -> Surface(
                        shape = CircleShape,
                        color = success.container,
                        modifier = Modifier.size(24.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            OpticalIcon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = success.content,
                                size = 16.dp,
                            )
                        }
                    }

                    is AiConnectivityTestUiState.Failed -> Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.size(24.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            OpticalIcon(
                                imageVector = Icons.Rounded.PriorityHigh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                size = 16.dp,
                            )
                        }
                    }
                }
            }
        }
    }

    val shapes = rememberAnimatedSegmentedShapes(shapeIndex, shapeCount)
    val colors = settingsItemColors()
    // 测试进行中不置灰整行，保留 M3E LoadingIndicator 的品牌色，仅关闭点击防连点。
    if (!rowEnabled || isTesting) {
        SegmentedListItem(
            shapes = shapes,
            enabled = rowEnabled,
            colors = colors,
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = leadingSlot,
            content = titleSlot,
            supportingContent = supportingSlot,
            trailingContent = trailingSlot,
        )
    } else {
        SegmentedListItem(
            onClick = onTest,
            shapes = shapes,
            enabled = true,
            colors = colors,
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = leadingSlot,
            content = titleSlot,
            supportingContent = supportingSlot,
            trailingContent = trailingSlot,
        )
    }
}

/**
 * 额度行：和「服务商」「模型」同组，选中云端时展开、切走时收起。
 *
 * 取不到时同样占位并说明，用户才能分清「没额度」和「没网络」。
 */
@Composable
private fun QuotaRow(
    usage: AiUsageUiState,
    shapeIndex: Int,
    shapeCount: Int,
    onRetry: () -> Unit,
) {
    val ready = usage as? AiUsageUiState.Ready
    SettingsQuotaItem(
        title = stringResource(R.string.ai_usage_title),
        value = when (usage) {
            is AiUsageUiState.Ready -> if (usage.usage.quotaUnlimited) {
                stringResource(R.string.ai_usage_unlimited)
            } else {
                stringResource(
                    R.string.ai_usage_remaining,
                    formatTokens(usage.usage.remainingTokens ?: 0L),
                )
            }
            AiUsageUiState.Loading, AiUsageUiState.Hidden ->
                stringResource(R.string.ai_usage_loading)
            AiUsageUiState.Unavailable -> stringResource(R.string.ai_usage_unavailable)
        },
        supporting = when (usage) {
            is AiUsageUiState.Ready -> if (usage.usage.quotaUnlimited) {
                stringResource(R.string.ai_usage_unlimited_footer, usage.usage.requestCount)
            } else {
                stringResource(
                    R.string.ai_usage_footer,
                    formatTokens(usage.usage.dailyQuota),
                    usage.usage.requestCount,
                )
            }
            AiUsageUiState.Loading, AiUsageUiState.Hidden ->
                stringResource(R.string.ai_usage_loading_hint)
            AiUsageUiState.Unavailable -> stringResource(R.string.ai_usage_unavailable_hint)
        },
        fraction = ready?.usage?.takeUnless { it.quotaUnlimited }?.usedFraction,
        leading = { OpticalIconSlot(Icons.Rounded.DonutLarge) },
        onRetry = onRetry.takeIf { usage == AiUsageUiState.Unavailable },
        shapeIndex = shapeIndex,
        shapeCount = shapeCount,
    )
}

/**
 * 服务商菜单：两组，第一组是可选中的服务商，第二组是「新建服务商」动作。
 * 样式细节（内边距、间距、同心圆角、按压形变）都由 [AppMenu] 统一处理。
 */
@Composable
private fun ProviderMenu(
    expanded: Boolean,
    cloudEnabled: Boolean,
    selectedProviderId: String?,
    onDismiss: () -> Unit,
    onSelectProvider: (String) -> Unit,
    onNewProvider: () -> Unit,
) {
    val noneLabel = stringResource(R.string.ai_provider_none)
    val cloudLabel = stringResource(R.string.ai_provider_cloud)
    val newLabel = stringResource(R.string.ai_provider_new)

    val providerEntries = buildList {
        add(
            MenuEntry(
                label = noneLabel,
                selected = selectedProviderId == null,
                onClick = {
                    onDismiss()
                    onSelectProvider(Constants.AI_PROVIDER_NONE)
                },
            ),
        )
        if (cloudEnabled) {
            add(
                MenuEntry(
                    label = cloudLabel,
                    selected = selectedProviderId == Constants.AI_PROVIDER_CLOUD,
                    onClick = {
                        onDismiss()
                        onSelectProvider(Constants.AI_PROVIDER_CLOUD)
                    },
                ),
            )
        }
    }
    val actionEntries = listOf(
        MenuEntry(
            label = newLabel,
            leadingIcon = Icons.Rounded.Add,
            onClick = {
                onDismiss()
                onNewProvider()
            },
        ),
    )

    AppMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        groups = listOf(providerEntries, actionEntries),
    )
}

/**
 * 云端专属区块的进入与退出动画：进页面直接落位，只有用户主动切换服务商时才展开，并遵循系统减少动态效果设置。
 */
private fun cloudDetailsEnter(
    userSwitchedProvider: Boolean,
    animationsEnabled: Boolean,
): EnterTransition = if (userSwitchedProvider && animationsEnabled) {
    expandVertically(expandFrom = Alignment.Top) + fadeIn()
} else {
    EnterTransition.None
}

private fun cloudDetailsExit(animationsEnabled: Boolean): ExitTransition =
    if (animationsEnabled) {
        shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
    } else {
        ExitTransition.None
    }

/** 千分位，别让用户数位数。 */
private fun formatTokens(value: Long): String = NumberFormat.getIntegerInstance().format(value)
