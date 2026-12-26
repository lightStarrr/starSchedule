package com.star.schedule.feature.schedule.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.R
import com.star.schedule.core.database.entity.LessonTimeEntity
import com.star.schedule.core.model.ScheduledCourse
import com.star.schedule.core.designsystem.component.AppMenu
import com.star.schedule.core.designsystem.component.MenuEntry
import com.star.schedule.core.designsystem.component.OpticalButtonDefaults
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.OpticalLabel
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.showsScrim
import com.star.schedule.feature.wallpaper.presentation.WallpaperBackground
import com.star.schedule.feature.wallpaper.presentation.rememberWallpaperForegroundColors
import java.time.LocalDate

@Composable
fun ScheduleHomeRoute(
    viewModel: ScheduleHomeViewModel,
    onTimetableSettingsClick: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onContentReady: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnContentReady by rememberUpdatedState(onContentReady)
    LaunchedEffect(state.isLoading) {
        if (!state.isLoading) currentOnContentReady()
    }

    ScheduleHomeStateScreen(
        state = state,
        wallpaperOverride = state.wallpaperState,
        onTimetableSettingsClick = onTimetableSettingsClick,
        onSettingsClick = onSettingsClick,
        onPreviousWeekClick = viewModel::previousWeek,
        onNextWeekClick = viewModel::nextWeek,
    )
}

@Composable
internal fun ScheduleHomeStateScreen(
    state: ScheduleHomeUiState,
    wallpaperOverride: WallpaperState,
    onTimetableSettingsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onPreviousWeekClick: () -> Unit,
    onNextWeekClick: () -> Unit,
) {
    val weekEndDate = state.weekStartDate.plusDays(6)
    ScheduleHomeScreen(
        currentWeek = state.currentWeek,
        dateRange = stringResource(
            R.string.home_date_range_template,
            state.weekStartDate.monthValue,
            state.weekStartDate.dayOfMonth,
            weekEndDate.monthValue,
            weekEndDate.dayOfMonth,
        ),
        lessonTimes = state.lessonTimes,
        courses = state.courses,
        hasTimetable = state.hasTimetable,
        isLoading = state.isLoading,
        weekStartDate = state.weekStartDate,
        showWeekend = state.showWeekend,
        rowHeight = state.rowHeightDp.dp,
        wallpaperState = wallpaperOverride,
        onTimetableSettingsClick = onTimetableSettingsClick,
        onSettingsClick = onSettingsClick,
        onPreviousWeekClick = onPreviousWeekClick,
        onNextWeekClick = onNextWeekClick,
        onSelectWeekClick = {},
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ScheduleHomeScreen(
    currentWeek: Int,
    dateRange: String,
    onTimetableSettingsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onPreviousWeekClick: () -> Unit,
    onNextWeekClick: () -> Unit,
    onSelectWeekClick: () -> Unit,
    modifier: Modifier = Modifier,
    lessonTimes: List<LessonTimeEntity> = emptyList(),
    courses: List<ScheduledCourse> = emptyList(),
    hasTimetable: Boolean = true,
    isLoading: Boolean = false,
    weekStartDate: LocalDate = LocalDate.now().with(java.time.DayOfWeek.MONDAY),
    showWeekend: Boolean = true,
    rowHeight: Dp = 60.dp,
    wallpaperState: WallpaperState = WallpaperState.None,
) {
    var weekNavigationHeightPx by remember { mutableIntStateOf(0) }
    val weekNavigationHeight = with(LocalDensity.current) { weekNavigationHeightPx.toDp() }
    val foregroundColors = rememberWallpaperForegroundColors(wallpaperState)

    Box(
        modifier = modifier
            .fillMaxSize()
            // 与设置页统一：二级页面用 surfaceContainer 打底，卡片/网格才浮得起来。
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        WallpaperBackground(
            state = wallpaperState,
            modifier = Modifier.fillMaxSize(),
        )
        if (wallpaperState.showsScrim) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.46f)),
            )
        }
        val emptyState = determineTimetableEmptyState(
            isLoading = isLoading,
            hasTimetable = hasTimetable,
            lessonTimes = lessonTimes,
            courses = courses,
            currentWeek = currentWeek,
        )
        Column(modifier = Modifier.fillMaxSize()) {
            ScheduleHomeHeader(
                currentWeek = currentWeek,
                dateRange = dateRange,
                primaryTextColor = foregroundColors.top.primary,
                secondaryTextColor = foregroundColors.top.secondary,
                onTimetableSettingsClick = onTimetableSettingsClick,
                onSettingsClick = onSettingsClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 8.dp),
            )

            if (!isLoading && emptyState == null) {
                TimetableGrid(
                    lessonTimes = lessonTimes,
                    courses = courses,
                    currentWeek = currentWeek,
                    weekStartDate = weekStartDate,
                    showWeekend = showWeekend,
                    rowHeight = rowHeight,
                    bottomContentPadding = weekNavigationHeight + 8.dp,
                    headerPrimaryColor = foregroundColors.top.primary,
                    headerSecondaryColor = foregroundColors.top.secondary,
                    timePrimaryColor = foregroundColors.leftColumn.primary,
                    timeSecondaryColor = foregroundColors.leftColumn.secondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            } else if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator()
                }
            }
        }

        if (emptyState != null) {
            EmptyTimetableState(
                state = emptyState,
                titleColor = foregroundColors.center.primary,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = weekNavigationHeight),
            )
        }

        WeekNavigationSplitButtons(
            onPreviousWeekClick = onPreviousWeekClick,
            onNextWeekClick = onNextWeekClick,
            onSelectWeekClick = onSelectWeekClick,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .onSizeChanged { weekNavigationHeightPx = it.height }
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun ScheduleHomeHeader(
    currentWeek: Int,
    dateRange: String,
    primaryTextColor: Color,
    secondaryTextColor: Color,
    onTimetableSettingsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expandedOverflowCount by rememberSaveable { mutableIntStateOf(0) }
    var chosenOverflowCount by remember { mutableIntStateOf(-1) }

    LaunchedEffect(chosenOverflowCount) {
        if (chosenOverflowCount >= 0 && expandedOverflowCount > 0 && expandedOverflowCount != chosenOverflowCount) {
            expandedOverflowCount = chosenOverflowCount
        }
    }

    SubcomposeLayout(modifier = modifier) { constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val horizontalSpacing = 12.dp.roundToPx()
        val headerInfo = subcompose(ScheduleHomeHeaderSlot.INFO) {
            ScheduleHomeHeaderInfo(
                currentWeek = currentWeek,
                dateRange = dateRange,
                primaryTextColor = primaryTextColor,
                secondaryTextColor = secondaryTextColor,
            )
        }.single().measure(childConstraints)

        val variants = listOf(
            HeaderActionVariant(HeaderActionLabelMode.FIRST_ONLY, overflowCount = 0),
            HeaderActionVariant(HeaderActionLabelMode.NONE, overflowCount = 0),
            HeaderActionVariant(HeaderActionLabelMode.NONE, overflowCount = 1),
            HeaderActionVariant(HeaderActionLabelMode.NONE, overflowCount = 2),
        )
        val actionConstraints = Constraints(maxHeight = constraints.maxHeight)
        val actionPlaceables = variants.map { variant ->
            subcompose(variant.labelMode.slot to variant.overflowCount) {
                HeaderSplitButtons(
                    labelMode = variant.labelMode,
                    overflowCount = variant.overflowCount,
                    expandedOverflowCount = expandedOverflowCount,
                    onExpandedOverflowCountChange = { expandedOverflowCount = it },
                    onTimetableSettingsClick = onTimetableSettingsClick,
                    onSettingsClick = onSettingsClick,
                )
            }.single().measure(actionConstraints)
        }
        val availableWidth = constraints.maxWidth
        val selectedActionIndex = actionPlaceables.indexOfFirst { actions ->
            headerInfo.width + horizontalSpacing + actions.width <= availableWidth
        }

        if (selectedActionIndex >= 0) {
            chosenOverflowCount = variants[selectedActionIndex].overflowCount
            val actions = actionPlaceables[selectedActionIndex]
            val layoutHeight = maxOf(headerInfo.height, actions.height)
            layout(availableWidth, layoutHeight) {
                headerInfo.placeRelative(0, 0)
                actions.placeRelative(availableWidth - actions.width, 0)
            }
        } else {
            val compactActionIndex = variants.indices.firstOrNull { index ->
                variants[index].labelMode == HeaderActionLabelMode.NONE &&
                    actionPlaceables[index].width <= availableWidth
            } ?: variants.lastIndex
            chosenOverflowCount = variants[compactActionIndex].overflowCount
            val compactActions = actionPlaceables[compactActionIndex]
            val layoutWidth = maxOf(constraints.minWidth, headerInfo.width, compactActions.width)
            val layoutHeight = headerInfo.height + horizontalSpacing + compactActions.height
            layout(layoutWidth, layoutHeight) {
                headerInfo.placeRelative(0, 0)
                compactActions.placeRelative(layoutWidth - compactActions.width, headerInfo.height + horizontalSpacing)
            }
        }
    }
}

@Composable
private fun ScheduleHomeHeaderInfo(
    currentWeek: Int,
    dateRange: String,
    primaryTextColor: Color,
    secondaryTextColor: Color,
) {
    Column {
        Text(
            text = stringResource(R.string.week_label_template, currentWeek),
            color = primaryTextColor,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = dateRange,
            color = secondaryTextColor,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
        )
    }
}

private enum class ScheduleHomeHeaderSlot {
    INFO,
    ACTIONS_FIRST_ONLY,
    ACTIONS_NONE,
}

private enum class HeaderActionLabelMode(
    val slot: ScheduleHomeHeaderSlot,
) {
    /** 只有第一个可见动作带文字，其余收成图标。 */
    FIRST_ONLY(ScheduleHomeHeaderSlot.ACTIONS_FIRST_ONLY),
    NONE(ScheduleHomeHeaderSlot.ACTIONS_NONE),
}

private data class HeaderActionVariant(
    val labelMode: HeaderActionLabelMode,
    val overflowCount: Int,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeaderSplitButtons(
    labelMode: HeaderActionLabelMode,
    overflowCount: Int,
    expandedOverflowCount: Int,
    onExpandedOverflowCountChange: (Int) -> Unit,
    onTimetableSettingsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val timetableSettingsLabel = stringResource(R.string.home_action_switch_timetable)
    val settingsLabel = stringResource(R.string.home_action_settings)

    val actions = listOf(
        HeaderAction(timetableSettingsLabel, Icons.Rounded.CalendarMonth, onTimetableSettingsClick),
        HeaderAction(settingsLabel, Icons.Rounded.Settings, onSettingsClick),
    )
    val visibleActions = actions.drop(overflowCount)
    val visibleItemCount = visibleActions.size + if (overflowCount > 0) 1 else 0

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val iconSize = ButtonDefaults.iconSizeFor(ToggleButtonSize.Medium.height)
        visibleActions.forEachIndexed { index, action ->
            val position = connectedPosition(index, visibleItemCount)
            val showLabel = labelMode == HeaderActionLabelMode.FIRST_ONLY &&
                index == 0 && overflowCount == 0
            val contentPadding = if (showLabel) {
                OpticalButtonDefaults.connectedButtonContentPadding(
                    index = index,
                    count = visibleItemCount,
                    baseHorizontal = 13.dp,
                    outerHorizontal = 18.dp,
                    vertical = 10.dp,
                    leadingIcon = action.icon,
                    textStyle = MaterialTheme.typography.labelLarge,
                    iconSizeOverride = iconSize,
                )
            } else {
                connectedIconContentPadding(position)
            }
            ConnectedActionButton(
                position = position,
                onClick = action.onClick,
                contentDescription = action.label,
                contentPadding = contentPadding,
            ) {
                if (showLabel) {
                    OpticalLabel(
                        text = action.label,
                        leadingIcon = action.icon,
                        style = MaterialTheme.typography.labelLarge,
                        iconSizeOverride = iconSize,
                    )
                } else {
                    OpticalIcon(
                        imageVector = action.icon,
                        contentDescription = null,
                        size = iconSize,
                    )
                }
            }
        }
        if (overflowCount > 0) {
            OverflowMenuButton(
                actions = actions.take(overflowCount),
                connectedPosition = connectedPosition(visibleActions.size, visibleItemCount),
                isExpanded = expandedOverflowCount == overflowCount,
                onExpandedChange = { expanded ->
                    onExpandedOverflowCountChange(if (expanded) overflowCount else 0)
                },
                modifier = Modifier,
            )
        }
    }
}

private data class HeaderAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

private fun connectedPosition(index: Int, itemCount: Int): ConnectedButtonPosition = when {
    itemCount <= 1 -> ConnectedButtonPosition.STANDALONE
    index == 0 -> ConnectedButtonPosition.LEADING
    index == itemCount - 1 -> ConnectedButtonPosition.TRAILING
    else -> ConnectedButtonPosition.MIDDLE
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverflowMenuButton(
    actions: List<HeaderAction>,
    connectedPosition: ConnectedButtonPosition,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val overflowDescription = stringResource(R.string.home_action_more)
    val connectedShapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
    val buttonShapes = when {
        isExpanded -> ToggleButtonShapes(
            shape = connectedShapes.shape,
            pressedShape = connectedShapes.pressedShape,
            checkedShape = CircleShape,
        )
        connectedPosition == ConnectedButtonPosition.STANDALONE -> ToggleButtonShapes(
            shape = CircleShape,
            pressedShape = CircleShape,
            checkedShape = CircleShape,
        )
        else -> connectedShapes
    }

    Box(modifier = modifier) {
        ToggleButton(
            checked = isExpanded,
            onCheckedChange = onExpandedChange,
            buttonSize = ToggleButtonSize.Small,
            shapes = buttonShapes,
            modifier = Modifier.semantics {
                contentDescription = overflowDescription
            },
            colors = ToggleButtonDefaults.colors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                checkedContainerColor = MaterialTheme.colorScheme.primary,
                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            OpticalIcon(
                imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                size = ButtonDefaults.iconSizeFor(ToggleButtonSize.Medium.height),
            )
        }

        AppMenu(
            expanded = isExpanded,
            onDismissRequest = { onExpandedChange(false) },
            groups = listOf(
                actions.map { action ->
                    MenuEntry(
                        label = action.label,
                        leadingIcon = action.icon,
                        onClick = {
                            action.onClick()
                            onExpandedChange(false)
                        },
                    )
                },
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WeekNavigationSplitButtons(
    onPreviousWeekClick: () -> Unit,
    onNextWeekClick: () -> Unit,
    onSelectWeekClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectWeekDescription = stringResource(R.string.select_week_number_title)

    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val navIconSize = ButtonDefaults.iconSizeFor(ToggleButtonSize.Medium.height)
        customItem(
            buttonGroupContent = {
                ConnectedActionButton(
                    position = ConnectedButtonPosition.LEADING,
                    onClick = onPreviousWeekClick,
                    contentDescription = stringResource(R.string.home_action_previous_week),
                    contentPadding = connectedIconContentPadding(ConnectedButtonPosition.LEADING),
                ) {
                    OpticalIcon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = null,
                        size = navIconSize,
                    )
                }
            },
            menuContent = {},
        )
        customItem(
            buttonGroupContent = {
                ConnectedActionButton(
                    position = ConnectedButtonPosition.MIDDLE,
                    onClick = onSelectWeekClick,
                    contentDescription = selectWeekDescription,
                    contentPadding = connectedIconContentPadding(ConnectedButtonPosition.MIDDLE),
                ) {
                    OpticalIcon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        size = navIconSize,
                    )
                }
            },
            menuContent = {},
        )
        customItem(
            buttonGroupContent = {
                ConnectedActionButton(
                    position = ConnectedButtonPosition.TRAILING,
                    onClick = onNextWeekClick,
                    contentDescription = stringResource(R.string.home_action_next_week),
                    contentPadding = connectedIconContentPadding(ConnectedButtonPosition.TRAILING),
                ) {
                    OpticalIcon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        size = navIconSize,
                    )
                }
            },
            menuContent = {},
        )
    }
}

private enum class ConnectedButtonPosition {
    LEADING,
    MIDDLE,
    TRAILING,
    STANDALONE,
}

/**
 * D 形分段纯图标按钮内边距：外侧半圆弧端上下角内收，向直缝侧偏移 `2.dp` 使纯图标落在容器面积重心上，
 * 并保持与默认 `ToggleButtonSize.Small` 一致的 `56.dp × 44.dp` 外框尺寸。
 */
private fun connectedIconContentPadding(position: ConnectedButtonPosition): PaddingValues = when (position) {
    ConnectedButtonPosition.LEADING -> PaddingValues(start = 18.dp, top = 10.dp, end = 14.dp, bottom = 10.dp)
    ConnectedButtonPosition.TRAILING -> PaddingValues(start = 14.dp, top = 10.dp, end = 18.dp, bottom = 10.dp)
    ConnectedButtonPosition.MIDDLE,
    ConnectedButtonPosition.STANDALONE,
    -> PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectedActionButton(
    position: ConnectedButtonPosition,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val shapes = when (position) {
        ConnectedButtonPosition.LEADING -> ButtonGroupDefaults.connectedLeadingButtonShapes()
        ConnectedButtonPosition.MIDDLE -> ButtonGroupDefaults.connectedMiddleButtonShapes()
        ConnectedButtonPosition.TRAILING -> ButtonGroupDefaults.connectedTrailingButtonShapes()
        ConnectedButtonPosition.STANDALONE ->
            ToggleButtonDefaults.shapesFor(ToggleButtonSize.Small.height)
    }
    val colors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        checkedContainerColor = MaterialTheme.colorScheme.primary,
        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
    )
    val semanticsModifier = modifier.semantics {
        this.contentDescription = contentDescription
    }
    if (contentPadding != null) {
        ToggleButton(
            checked = false,
            onCheckedChange = { onClick() },
            buttonSize = ToggleButtonSize.Small,
            contentPadding = contentPadding,
            shapes = shapes,
            modifier = semanticsModifier,
            colors = colors,
            content = content,
        )
    } else {
        ToggleButton(
            checked = false,
            onCheckedChange = { onClick() },
            buttonSize = ToggleButtonSize.Small,
            shapes = shapes,
            modifier = semanticsModifier,
            colors = colors,
            content = content,
        )
    }
}

@Preview(
    name = "Schedule home",
    widthDp = 412,
    heightDp = 915,
    showBackground = true,
)
@Composable
private fun ScheduleHomeScreenPreview() {
    StarScheduleTheme(dynamicColor = false) {
        ScheduleHomeScreen(
            currentWeek = 1,
            dateRange = "9/21–9/27",
            onTimetableSettingsClick = {},
            onSettingsClick = {},
            onPreviousWeekClick = {},
            onNextWeekClick = {},
            onSelectWeekClick = {},
        )
    }
}
