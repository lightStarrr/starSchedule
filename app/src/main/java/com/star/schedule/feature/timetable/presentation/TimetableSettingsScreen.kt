package com.star.schedule.feature.timetable.presentation

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.AppButton
import com.star.schedule.core.designsystem.component.AppTextButton
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.PageTopBar
import com.star.schedule.core.designsystem.component.SettingChevron
import com.star.schedule.core.designsystem.CourseBlockCornerRadius
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.platform.display.rememberScreenCornerRadius
import com.star.schedule.feature.settings.domain.TimetablePreview
import com.star.schedule.feature.settings.presentation.SettingsGroup
import com.star.schedule.feature.settings.presentation.SettingsListItem
import com.star.schedule.feature.timetable.presentation.components.RenameTimetableDialog
import com.star.schedule.feature.timetable.presentation.components.TimetableActionMenuFadeInMillis
import com.star.schedule.feature.timetable.presentation.components.TimetableActionMenuFadeOutMillis
import com.star.schedule.feature.timetable.presentation.components.TimetableActionScrimAlpha
import com.star.schedule.feature.timetable.presentation.components.TimetableCardActionOverlay
import com.star.schedule.feature.timetable.presentation.components.WallpaperSettingsCard
import com.star.schedule.feature.wallpaper.domain.RecentWallpaper
import com.star.schedule.feature.wallpaper.domain.SweepTarget
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.WallpaperSweepEvent
import com.star.schedule.feature.wallpaper.domain.seedArgb
import com.star.schedule.feature.wallpaper.domain.showsScrim
import com.star.schedule.feature.wallpaper.presentation.GeneratedWallpaperBackground
import com.star.schedule.feature.wallpaper.presentation.WallpaperOption
import com.star.schedule.feature.wallpaper.presentation.WallpaperSweepEffectBox
import com.star.schedule.feature.wallpaper.presentation.WallpaperSweepStore
import com.star.schedule.feature.wallpaper.presentation.WallpaperThumbnail
import com.star.schedule.feature.wallpaper.presentation.recentWallpaperOptions
import com.star.schedule.feature.wallpaper.presentation.warmGeneratedWallpaperBitmap
import com.star.schedule.feature.wallpaper.presentation.warmWallpaperThumbnailBitmap

@Composable
fun TimetableSettingsRoute(
    viewModel: TimetableSettingsViewModel,
    onBack: () -> Unit,
    onOpenRowHeight: (Long) -> Unit,
    onOpenCourses: (Long) -> Unit,
    onOpenLessonTimes: (Long) -> Unit,
    onOpenWallpaper: (Long) -> Unit,
    onCreateTimetable: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingStoreSweep by WallpaperSweepStore.pendingEvent.collectAsStateWithLifecycle()
    val effectiveState = remember(state, pendingStoreSweep) {
        val external = pendingStoreSweep?.takeIf {
            it.target == SweepTarget.TIMETABLE_SETTINGS_PREVIEW
        }
        if (state.sweepEvent == null && external != null) {
            state.copy(sweepEvent = external)
        } else {
            state
        }
    }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        viewModel.selectRecentFailed.collect {
            Toast.makeText(
                context,
                R.string.wallpaper_apply_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    TimetableSettingsScreen(
        state = effectiveState,
        onBack = onBack,
        onApply = viewModel::apply,
        onWallpaperClick = onOpenWallpaper,
        onSelectRecent = viewModel::selectRecent,
        onRowHeightClick = onOpenRowHeight,
        onCoursesClick = onOpenCourses,
        onLessonTimesClick = onOpenLessonTimes,
        onCreateTimetable = onCreateTimetable,
        onRename = viewModel::rename,
        onDelete = viewModel::delete,
        onConsumeSweepEvent = viewModel::consumeSweepEvent,
        loadWallpaperAccents = viewModel::loadWallpaperAccents,
    )
}

private fun RecentWallpaper.toWallpaperOption(): WallpaperOption = when (this) {
    RecentWallpaper.Default -> WallpaperOption.Default
    is RecentWallpaper.Generated -> WallpaperOption.Generated(design)
    is RecentWallpaper.Image -> WallpaperOption.Image(path, contentHash, scrimEnabled, seedArgb)
}

private fun WallpaperOption.toRecentWallpaper(): RecentWallpaper = when (this) {
    WallpaperOption.Default -> RecentWallpaper.Default
    is WallpaperOption.Generated -> RecentWallpaper.Generated(design)
    is WallpaperOption.Image -> RecentWallpaper.Image(path, contentHash, scrimEnabled, seedArgb)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TimetableSettingsScreen(
    state: TimetableSettingsUiState,
    onBack: () -> Unit,
    onApply: (Long) -> Unit,
    onWallpaperClick: (Long) -> Unit,
    onSelectRecent: (Long, RecentWallpaper) -> Unit,
    onRowHeightClick: (Long) -> Unit,
    onCoursesClick: (Long) -> Unit,
    onLessonTimesClick: (Long) -> Unit,
    onCreateTimetable: () -> Unit,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onConsumeSweepEvent: (Long) -> Unit = {},
    loadWallpaperAccents: suspend (WallpaperState) -> List<Int> = { emptyList() },
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navigationBarInset = navigationBarBottomInset()
    // 这个页面整页和预览卡都在按折叠进度缩放，系统拉伸回弹会把卡片一起拉变形；
    // 而顶栏收起后再把回弹交回系统，滚动到底和折叠结束的时机仍会打架，
    // 所以这里一律不启用系统回弹（显式传 null，不传时会退回系统默认实现）。
    // 长按卡片弹出的操作菜单：id 与开关通过 rememberSaveable 跨旋转保留，
    // 卡片屏幕坐标 bounds 随横竖屏重排实时重测，避免复用旧方向坐标。
    var actionMenuTimetableId by rememberSaveable { mutableStateOf<Long?>(null) }
    var actionMenuBounds by remember { mutableStateOf(Rect.Zero) }
    // 单独记展开状态：关闭时不清空 actionMenuTimetableId，淡出动画期间还得知道按钮画在哪。
    var actionMenuOpen by rememberSaveable { mutableStateOf(false) }
    var renamingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val renaming = renamingId?.let { id -> state.previews.firstOrNull { it.id == id } }
    val deleting = deletingId?.let { id -> state.previews.firstOrNull { it.id == id } }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        // 内容滑到手势条下面，手势条后面才不会留一条纯背景的带子。
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PageTopBar(
                title = stringResource(R.string.timetable_settings_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                LoadingIndicator()
            }
        } else {
            // 数据就绪后才创建 PagerState，initialPage 直接落在当前已应用课表，
            // 避免加载前先停在 0 号页再从最左侧动画滚到目标位置。
            // 不在这一层直接读 currentPage / settledPage，避免左右滑卡过半时触发整页重组。
            val initialPage = state.previews
                .indexOfFirst { it.id == state.currentId }
                .coerceAtLeast(0)
            val pagerState = rememberPagerState(
                initialPage = initialPage,
                pageCount = { state.previews.size + 1 },
            )
            // 翻页、点卡片外面都要能把菜单收起来；drop(1) 跳过旋转重建首帧发射，避免把已恢复的菜单立即关掉。
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.currentPage }.drop(1).collect { actionMenuOpen = false }
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                val containerSize = LocalWindowInfo.current.containerSize
                val density = LocalDensity.current
                // 真实的高宽比：竖屏 >1，横屏 <1。不做下限夹取，横屏时卡片才会跟着变扁变宽。
                val screenAspect = (
                    containerSize.height.coerceAtLeast(1).toFloat() /
                        containerSize.width.coerceAtLeast(1).toFloat()
                    ).coerceAtLeast(0.2f)
                // 顶栏折叠会让 innerPadding 每帧变化，maxHeight 也就跟着变；
                // 若在顶栏折叠状态下旋转屏幕，恢复首帧的 maxHeight 已多出折叠掉的顶栏高度，
                // 加上负值 heightOffset 还原为「顶栏完全展开时」的基准可用高度。
                val viewportHeight = remember(
                    containerSize,
                    density,
                ) {
                    maxHeight + with(density) { scrollBehavior.state.heightOffset.toDp() }
                }
                // 尺寸受两个方向同时约束：不能超出剩余高度，也不能横向超出窗口。
                // 先由可用高度反推宽度，再用窗口宽度收一次，最后按比例得到高度。
                // 顶栏与内容之间的留白也要从可用高度里扣掉，否则卡片会把下面的「行高」行顶出去。
                val availableHeight = (viewportHeight - PreviewCardBelowSpace - PageContentTopSpacing)
                    .coerceAtLeast(0.dp)
                val cardMaxWidth = (availableHeight / screenAspect)
                    .coerceAtMost(maxWidth * PreviewCardWidthMaxFraction)
                    .coerceIn(PreviewCardMinWidth, PreviewCardMaxWidth)
                val cardMaxHeight = cardMaxWidth * screenAspect
                // 折叠进度在这一层统一持有：预览卡缩放和下面的滚动钳制读的是同一个值。
                val progress = rememberPreviewCollapseProgress(scrollBehavior.state)
                val scrollState = rememberScrollState()
                // 预览卡比顶栏晚缩几帧，期间多出来的上滑量按「缩完之后」的滚动上限提前吃掉，
                // 否则卡片缩完滚动值被钳回，内容会先被顶上去再掉下来（见 previewScrollOverflow）。
                val previewScrollClamp = remember(
                    scrollState,
                    progress,
                    scrollBehavior.state,
                    cardMaxWidth,
                    cardMaxHeight,
                    density,
                ) {
                    fun cardHeightPx(fraction: Float): Float = with(density) {
                        lerp(
                            cardMaxWidth,
                            PreviewCardCollapsedWidth,
                            fraction.coerceIn(0f, 1f),
                        ).toPx() * cardMaxHeight.value / cardMaxWidth.value
                    }
                    object : NestedScrollConnection {
                        override fun onPreScroll(
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            val pendingShrinkPx = cardHeightPx(progress.value) -
                                cardHeightPx(scrollBehavior.state.collapsedFraction)
                            return Offset(
                                0f,
                                previewScrollOverflow(
                                    available.y,
                                    scrollState.value,
                                    scrollState.maxValue,
                                    pendingShrinkPx,
                                ),
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(previewScrollClamp)
                        .verticalScroll(
                            state = scrollState,
                            overscrollEffect = null,
                        )
                        .padding(top = PageContentTopSpacing),
                ) {
                    TimetablePreviewPager(
                        pagerState = pagerState,
                        previews = state.previews,
                        currentId = state.currentId,
                        wallpapers = state.wallpapers,
                        pendingWallpapers = state.pendingWallpapers,
                        sweepEvent = state.sweepEvent,
                        onConsumeSweepEvent = onConsumeSweepEvent,
                        loadWallpaperAccents = loadWallpaperAccents,
                        // 直接传 Animatable：折叠进度在 layout / draw 阶段读，避免每帧重组卡片内容。
                        progress = progress,
                        maxCardWidth = cardMaxWidth,
                        maxCardHeight = cardMaxHeight,
                        onApply = onApply,
                        onCreateTimetable = onCreateTimetable,
                        scrimmedTimetableId = if (actionMenuOpen) actionMenuTimetableId else null,
                        onScrimmedBoundsChanged = { rect ->
                            if (actionMenuBounds != rect) {
                                actionMenuBounds = rect
                            }
                        },
                        onLongPress = { id, bounds ->
                            actionMenuTimetableId = id
                            actionMenuBounds = bounds
                            actionMenuOpen = true
                        },
                    )
                    TimetableSettingsDetails(
                        pagerState = pagerState,
                        state = state,
                        onWallpaperClick = onWallpaperClick,
                        onSelectRecent = onSelectRecent,
                        onRowHeightClick = onRowHeightClick,
                        onCoursesClick = onCoursesClick,
                        onLessonTimesClick = onLessonTimesClick,
                    )
                    Spacer(Modifier.height(24.dp + navigationBarInset))
                }
            }
        }
    }

    // 外层只负责「内容什么时候被移除」：进场不淡入（按钮各自做），
    // 退场保留 OUT 时长，否则一关就直接销毁，按钮的缩小动画来不及播。
    AnimatedVisibility(
        visible = actionMenuOpen,
        enter = fadeIn(tween(0)),
        exit = fadeOut(tween(TimetableActionMenuFadeOutMillis)),
    ) {
        val targetId = actionMenuTimetableId
        if (targetId != null && actionMenuBounds != Rect.Zero) {
            TimetableCardActionOverlay(
                bounds = actionMenuBounds,
                visible = actionMenuOpen,
                onRename = {
                    renamingId = targetId
                    actionMenuOpen = false
                },
                onDelete = {
                    deletingId = targetId
                    actionMenuOpen = false
                },
                onDismiss = { actionMenuOpen = false },
            )
        }
    }
    }

    renaming?.let { target ->
        RenameTimetableDialog(
            initialName = target.name,
            onDismiss = { renamingId = null },
            onConfirm = { name ->
                onRename(target.id, name)
                renamingId = null
            },
        )
    }

    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text(stringResource(R.string.timetable_delete_title)) },
            text = {
                Text(stringResource(R.string.timetable_delete_message, target.name))
            },
            confirmButton = {
                AppTextButton(
                    text = stringResource(R.string.action_delete),
                    onClick = {
                        onDelete(target.id)
                        deletingId = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                )
            },
            dismissButton = {
                AppTextButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { deletingId = null },
                )
            },
        )
    }
}

/**
 * 底部设置项独立订阅 [PagerState.settledPage]：
 * - 左右滑卡/惯性滑动期间不触发壁纸条与设置列表重建，避免打断 Pager 帧率；
 * - 卡片停稳后立刻同步切换到目标课表的壁纸条与设置项。
 */
@Composable
private fun TimetableSettingsDetails(
    pagerState: PagerState,
    state: TimetableSettingsUiState,
    onWallpaperClick: (Long) -> Unit,
    onSelectRecent: (Long, RecentWallpaper) -> Unit,
    onRowHeightClick: (Long) -> Unit,
    onCoursesClick: (Long) -> Unit,
    onLessonTimesClick: (Long) -> Unit,
) {
    val settledPage by remember(pagerState) {
        derivedStateOf { pagerState.settledPage }
    }
    val previewed = state.previews.getOrNull(settledPage) ?: return
    val wallpaperReady = previewed.id in state.wallpapers && state.recents.isNotEmpty()
    val currentWallpaper = when (val wallpaper = state.wallpapers[previewed.id]) {
        is WallpaperState.Ready -> WallpaperOption.Image(
            path = wallpaper.localPath,
            contentHash = wallpaper.contentHash,
            scrimEnabled = wallpaper.scrimEnabled,
            seedArgb = wallpaper.seedArgb,
        )
        is WallpaperState.Generated -> WallpaperOption.Generated(wallpaper.design)
        else -> WallpaperOption.Default
    }
    val available = remember(currentWallpaper, state.recents) {
        listOf(currentWallpaper) + recentWallpaperOptions(
            currentWallpaper,
            state.recents.map { it.toWallpaperOption() },
        )
    }
    val selected = state.pendingWallpapers[previewed.id]
        ?.toWallpaperOption()
        ?: currentWallpaper

    Spacer(Modifier.height(24.dp))
    SettingsGroup {
        WallpaperSettingsCard(
            timetableId = previewed.id,
            wallpaperReady = wallpaperReady,
            available = available,
            // 乐观选中优先：点下去的项原地展开，不等仓库写完。
            selected = selected,
            onOpenWallpaper = { onWallpaperClick(previewed.id) },
            onSelect = { option ->
                onSelectRecent(previewed.id, option.toRecentWallpaper())
            },
            shapeIndex = 0,
            shapeCount = 4,
        )
        SettingsListItem(
            title = stringResource(R.string.timetable_settings_row_height),
            supporting = stringResource(R.string.timetable_settings_row_height_support),
            onClick = { onRowHeightClick(previewed.id) },
            shapeIndex = 1,
            shapeCount = 4,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(
                            R.string.row_height_value,
                            previewed.rowHeight,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingChevron()
                }
            },
        )
        SettingsListItem(
            title = stringResource(R.string.timetable_settings_courses),
            supporting = stringResource(R.string.timetable_settings_courses_support),
            onClick = { onCoursesClick(previewed.id) },
            shapeIndex = 2,
            shapeCount = 4,
            trailing = { SettingChevron() },
        )
        SettingsListItem(
            title = stringResource(R.string.timetable_settings_lesson_times),
            supporting = stringResource(
                R.string.timetable_settings_lesson_times_support,
            ),
            onClick = { onLessonTimesClick(previewed.id) },
            shapeIndex = 3,
            shapeCount = 4,
            trailing = { SettingChevron() },
        )
    }
}

/**
 * 预览卡的折叠进度：对顶栏 [TopAppBarState.collapsedFraction] 做指数平滑，
 * 提到 Screen 层持有，预览卡缩放和列表的滚动钳制共用同一个值。
 */
@Composable
private fun rememberPreviewCollapseProgress(
    topBarState: TopAppBarState,
): Animatable<Float, AnimationVector1D> {
    // 折叠进度不直接照着滚，而是做指数平滑（一阶低通，Unity 里叫 SmoothDamp）：
    // 每帧按 dt 把当前值往目标靠一定比例。目标一直在变也不会有问题——
    // 弹簧那种「每次重设目标就把速度清零」的做法，慢速滚动时会一直追不上，看着像卡住。
    // Animatable 的值是 State，下面都在测量/绘制阶段读，不会引起重组。
    val progress = remember { Animatable(topBarState.collapsedFraction) }
    LaunchedEffect(topBarState) {
        var lastFrameNanos = 0L
        while (isActive) {
            // 停下来时不占帧：等目标真的变了再开始追。
            snapshotFlow { topBarState.collapsedFraction }.first { it != progress.value }
            lastFrameNanos = 0L
            while (isActive) {
                // 每帧重新读目标，而不是「一变就重启动画」——后者会把速度清零，慢速拖动时几乎不动。
                val frameNanos = withFrameNanos { it }
                val deltaSeconds = if (lastFrameNanos == 0L) {
                    PreviewFollowFrameFallback
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastFrameNanos = frameNanos
                val target = topBarState.collapsedFraction
                val current = progress.value
                val diff = target - current
                if (abs(diff) <= PreviewFollowEpsilon) {
                    progress.snapTo(target)
                    break
                }
                val alpha = 1f - exp(-deltaSeconds / PreviewFollowTimeConstant)
                progress.snapTo(current + diff * alpha)
            }
        }
    }
    return progress
}

/**
 * 顶部预览：左右滑动看不同课表，最右一张是「新建」占位。
 * 滑动只改变预览，真正切换要点下面的「应用」，避免顺手一滑就把课表换掉。
 */
@Composable
private fun TimetablePreviewPager(
    pagerState: PagerState,
    previews: List<TimetablePreview>,
    currentId: Long?,
    wallpapers: Map<Long, WallpaperState>,
    pendingWallpapers: Map<Long, RecentWallpaper>,
    sweepEvent: WallpaperSweepEvent?,
    onConsumeSweepEvent: (Long) -> Unit,
    loadWallpaperAccents: suspend (WallpaperState) -> List<Int>,
    progress: Animatable<Float, AnimationVector1D>,
    maxCardWidth: Dp,
    maxCardHeight: Dp,
    onApply: (Long) -> Unit,
    onCreateTimetable: () -> Unit,
    scrimmedTimetableId: Long?,
    onScrimmedBoundsChanged: (Rect) -> Unit,
    onLongPress: (Long, Rect) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 记住一个稳定回调，页面拿到的是同一个函数实例，折叠时上层重组才能跳过页面内容。
    val onSelectPage: (Int) -> Unit = remember(pagerState, scope) {
        { page -> scope.launch { pagerState.animateScrollToPage(page) } }
    }

    // 首次进入及横竖屏旋转均由 rememberPagerState 保持用户当前浏览页；
    // 仅当已应用课表切换或课表数量实际变化时，才主动把 Pager 对齐到目标课表。
    var syncedCurrentId by rememberSaveable { mutableStateOf(currentId) }
    var syncedPreviewCount by rememberSaveable { mutableIntStateOf(previews.size) }
    LaunchedEffect(currentId, previews.size) {
        if (currentId != syncedCurrentId || previews.size != syncedPreviewCount) {
            syncedCurrentId = currentId
            syncedPreviewCount = previews.size
            val index = previews.indexOfFirst { it.id == currentId }
            if (index >= 0 && pagerState.currentPage != index) {
                pagerState.animateScrollToPage(index)
            }
        }
    }
    // 从壁纸预览页为非当前课表应用壁纸返回时，若页面重建后未停在目标课表页，直接落位到该课表以完整呈现光波。
    LaunchedEffect(sweepEvent?.id, previews.size) {
        val targetId = sweepEvent?.timetableId ?: return@LaunchedEffect
        val index = previews.indexOfFirst { it.id == targetId }
        if (index >= 0 && pagerState.currentPage != index) {
            pagerState.scrollToPage(index)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // 左右各留 (宽 - 卡片宽)/2，居中的那一页才落在屏幕正中，两侧各露出半张相邻课表。
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // 卡片尺寸由上层按可用高度算好传进来；圆角按实际可用宽度等比缩放。
            // 圆角跟着设备屏幕走：屏幕圆角多大，就按「卡片宽 / 屏幕宽」等比缩到卡片上；
            // 取不到（模拟器、老系统）时退回 24dp。
            val screenCornerRadius = rememberScreenCornerRadius()
            val cardCorner = if (screenCornerRadius > 0.dp && maxWidth > 0.dp) {
                (screenCornerRadius * (maxCardWidth / maxWidth))
                    .coerceIn(PreviewCardMinCorner, PreviewCardMaxCorner)
            } else {
                PreviewCardFallbackCorner
            }
            // pageSize 与 contentPadding 传的是「会自己读折叠进度」的对象，
            // pager 在测量时才取值，所以折叠过程中这一层不会重组。
            val pageSize = remember(progress, maxCardWidth) {
                CollapsingPageSize(progress, maxCardWidth, PreviewCardCollapsedWidth)
            }
            val contentPadding = remember(progress, maxWidth, maxCardWidth) {
                CollapsingContentPadding(
                    progress = progress,
                    viewportWidth = maxWidth,
                    expandedWidth = maxCardWidth,
                    collapsedWidth = PreviewCardCollapsedWidth,
                )
            }
            HorizontalPager(
                state = pagerState,
                contentPadding = contentPadding,
                pageSpacing = 12.dp,
                pageSize = pageSize,
                // 预组合并预热视口外相邻一页，避免滑卡中途才新建卡片、主题和壁纸位图造成掉帧。
                beyondViewportPageCount = 1,
                // 横向翻到头同样不显示超出回弹，理由同页面纵向滚动。
                overscrollEffect = null,
            ) { page ->
                val preview = previews.getOrNull(page)
                val wallpaper = preview?.let {
                    resolvePreviewWallpaperState(
                        persisted = wallpapers[it.id],
                        pending = pendingWallpapers[it.id],
                    )
                } ?: WallpaperState.None
                val pageSweepEvent = preview?.let { p ->
                    sweepEvent?.takeIf { it.timetableId == p.id }
                }
                val isScrimmed = scrimmedTimetableId != null && preview?.id == scrimmedTimetableId
                TimetablePreviewPage(
                    page = page,
                    preview = preview,
                    wallpaper = wallpaper,
                    sweepEvent = pageSweepEvent,
                    onConsumeSweepEvent = onConsumeSweepEvent,
                    loadWallpaperAccents = loadWallpaperAccents,
                    applied = preview != null && preview.id == currentId,
                    progress = progress,
                    maxCardWidth = maxCardWidth,
                    maxCardHeight = maxCardHeight,
                    corner = cardCorner,
                    scrimmed = isScrimmed,
                    onScrimmedBoundsChanged = if (isScrimmed) onScrimmedBoundsChanged else null,
                    onSelect = onSelectPage,
                    onCreateTimetable = onCreateTimetable,
                    onLongPress = onLongPress,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        ApplyTimetableButton(
            pagerState = pagerState,
            previews = previews,
            currentId = currentId,
            onApply = onApply,
        )
    }
}

/**
 * 应用按钮独立订阅 [PagerState.currentPage]：
 * 滑动过半立即切换可用态，同时不触发上层 [HorizontalPager] 重组。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ApplyTimetableButton(
    pagerState: PagerState,
    previews: List<TimetablePreview>,
    currentId: Long?,
    onApply: (Long) -> Unit,
) {
    val currentPage by remember(pagerState) {
        derivedStateOf { pagerState.currentPage }
    }
    val previewed = previews.getOrNull(currentPage)
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AppButton(
            text = stringResource(R.string.timetable_settings_apply),
            onClick = { previewed?.let { onApply(it.id) } },
            enabled = previewed != null && previewed.id != currentId,
            leadingIcon = Icons.Rounded.Check,
        )
    }
}

/**
 * 一页预览。参数全部取稳定值（[TimetablePreview] 标了 @Immutable、[Animatable] 是 @Stable），
 * 所以顶栏折叠导致上层重组时，这里会被跳过；缩放发生在 layout / draw 阶段。
 */
@Composable
private fun TimetablePreviewPage(
    page: Int,
    preview: TimetablePreview?,
    wallpaper: WallpaperState,
    sweepEvent: WallpaperSweepEvent?,
    onConsumeSweepEvent: (Long) -> Unit,
    loadWallpaperAccents: suspend (WallpaperState) -> List<Int>,
    applied: Boolean,
    progress: Animatable<Float, AnimationVector1D>,
    maxCardWidth: Dp,
    maxCardHeight: Dp,
    corner: Dp,
    scrimmed: Boolean,
    onScrimmedBoundsChanged: ((Rect) -> Unit)?,
    onSelect: (Int) -> Unit,
    onCreateTimetable: () -> Unit,
    onLongPress: (Long, Rect) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.height(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) {
                Text(
                    text = preview.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (applied) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (preview == null) {
            NewTimetableCard(
                progress = progress,
                maxWidth = maxCardWidth,
                maxHeight = maxCardHeight,
                corner = corner,
                onClick = onCreateTimetable,
            )
        } else {
            TimetablePreviewCard(
                preview = preview,
                wallpaper = wallpaper,
                sweepEvent = sweepEvent,
                onConsumeSweepEvent = onConsumeSweepEvent,
                loadWallpaperAccents = loadWallpaperAccents,
                applied = applied,
                progress = progress,
                maxWidth = maxCardWidth,
                maxHeight = maxCardHeight,
                corner = corner,
                scrimmed = scrimmed,
                onScrimmedBoundsChanged = onScrimmedBoundsChanged,
                onClick = { onSelect(page) },
                onLongPress = { bounds -> onLongPress(preview.id, bounds) },
            )
        }
    }
}

/**
 * 折叠缩放全部走 layout + draw：
 * - `layout` 里读 [TopAppBarState.collapsedFraction]，只让测量阶段失效；
 * - 子节点始终按最大尺寸测量，约束不变，所以缩小时不会重新测量里面的 Canvas；
 * - 真正的缩放交给 `graphicsLayer`，只触发重绘。
 *
 * 三者加起来，滚动过程中卡片内容既不会重组、也不会重测。
 */
private fun Modifier.previewCardSize(
    progress: Animatable<Float, AnimationVector1D>,
    maxWidth: Dp,
    maxHeight: Dp,
): Modifier = this
    .layout { measurable, _ ->
        val fraction = progress.value.coerceIn(0f, 1f)
        val width = lerp(maxWidth, PreviewCardCollapsedWidth, fraction).roundToPx()
        // 高度始终由宽度按同一比例推出来：宽高各自插值会让卡片越缩越扁。
        val height = (width.toFloat() * maxHeight.value / maxWidth.value).roundToInt()
        val placeable = measurable.measure(
            Constraints.fixed(maxWidth.roundToPx(), maxHeight.roundToPx()),
        )
        layout(width, height) { placeable.place(0, 0) }
    }
    .graphicsLayer {
        val fraction = progress.value.coerceIn(0f, 1f)
        val scaledWidth = lerp(maxWidth, PreviewCardCollapsedWidth, fraction).toPx()
        scaleX = scaledWidth / maxWidth.toPx()
        scaleY = scaledWidth / maxWidth.toPx()
        transformOrigin = TransformOrigin(0f, 0f)
    }

@Composable
private fun TimetablePreviewCard(
    preview: TimetablePreview,
    wallpaper: WallpaperState,
    sweepEvent: WallpaperSweepEvent?,
    onConsumeSweepEvent: (Long) -> Unit,
    loadWallpaperAccents: suspend (WallpaperState) -> List<Int>,
    applied: Boolean,
    progress: Animatable<Float, AnimationVector1D>,
    maxWidth: Dp,
    maxHeight: Dp,
    corner: Dp,
    scrimmed: Boolean,
    onScrimmedBoundsChanged: ((Rect) -> Unit)?,
    onClick: () -> Unit,
    onLongPress: (Rect) -> Unit,
) {
    // 长按要知道卡片在屏幕上的位置，菜单按钮才好画在卡片正中。
    // 用非 State 引用保存边界，避免左右滑卡每帧 onGloballyPositioned 都触发 Compose Snapshot 写入；
    // 仅在当前卡片打开长按菜单时才通过 onScrimmedBoundsChanged 同步最新边界（含横竖屏旋转重排）。
    val boundsRef = remember { arrayOf(Rect.Zero) }
    val cardShape = remember(corner) { RoundedCornerShape(corner) }
    val density = LocalDensity.current
    val appContext = LocalContext.current.applicationContext
    val cardSizePx = remember(maxWidth, maxHeight, density) {
        with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
    }
    val scrimColor = MaterialTheme.colorScheme.scrim
    val scrimAlpha = animateFloatAsState(
        targetValue = if (scrimmed) TimetableActionScrimAlpha else 0f,
        animationSpec = tween(
            if (scrimmed) TimetableActionMenuFadeInMillis else TimetableActionMenuFadeOutMillis,
        ),
        label = "timetableCardScrim",
    )

    Box(
        modifier = Modifier
            .previewCardSize(progress, maxWidth, maxHeight)
            .onGloballyPositioned {
                val rect = it.boundsInRoot()
                boundsRef[0] = rect
                onScrimmedBoundsChanged?.invoke(rect)
            }
            // clip 必须排在 clickable 前面：水波纹画在 clickable 那一层，
            // 顺序反了就是矩形的按压反馈盖在圆角卡片上。
            .clip(cardShape)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = { onLongPress(boundsRef[0]) },
            )
            // 长按菜单遮罩在绘制阶段读取透明值，避免淡入淡出期间每帧重组整个预览卡片。
            .drawWithContent {
                drawContent()
                val alpha = scrimAlpha.value
                if (alpha > 0f) {
                    drawRect(color = scrimColor.copy(alpha = alpha))
                }
            },
    ) {
        WallpaperSweepEffectBox(
            currentWallpaper = wallpaper,
            event = sweepEvent,
            onConsumeEvent = onConsumeSweepEvent,
            cornerRadius = corner,
            anticipationSeconds = PreviewCardSweepAnticipationSec,
            loadAccentColors = loadWallpaperAccents,
            preloadWallpaper = { stateToWarm, _ ->
                when (stateToWarm) {
                    WallpaperState.None -> Unit
                    is WallpaperState.Ready -> {
                        warmWallpaperThumbnailBitmap(
                            path = stateToWarm.localPath,
                            cacheKey = stateToWarm.contentHash,
                            targetPx = maxOf(cardSizePx.width, cardSizePx.height),
                        )
                    }
                    is WallpaperState.Generated -> {
                        warmGeneratedWallpaperBitmap(
                            context = appContext,
                            design = stateToWarm.design,
                            targetSize = cardSizePx,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            // 外框独立于内部折射纹理层绘制，既避免蓄力向心吸合把 2dp 边框线沿边缘 CLAMP 拉伸，
            // 又跟随 displayedWallpaper 在波前清场后再切换边框色，不在波纹出现前抢先变色。
            overlay = { displayedWallpaper ->
                val displayedSeed = displayedWallpaper.seedArgb?.let(::Color)
                StarScheduleTheme(
                    dynamicColor = displayedWallpaper is WallpaperState.None,
                    seedColor = displayedSeed,
                ) {
                    val border = when {
                        applied -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                        displayedWallpaper is WallpaperState.None ->
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        else -> null
                    }
                    if (border != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .border(border, cardShape),
                        )
                    }
                }
            },
        ) { frameWallpaper ->
            TimetablePreviewCardSurface(
                preview = preview,
                wallpaper = frameWallpaper,
                cardSizePx = cardSizePx,
            )
        }
    }
}

@Composable
private fun TimetablePreviewCardSurface(
    preview: TimetablePreview,
    wallpaper: WallpaperState,
    cardSizePx: IntSize,
) {
    val seedColor = wallpaper.seedArgb?.let(::Color)
    // 每张预览卡独立按自身壁纸取色，与课表主页的 StarScheduleTheme 保持一致。
    // 注意此处必须铺满完整矩形（圆角统一由外层 TimetablePreviewCard 的 clip(cardShape) 裁切），
    // 否则离屏快照四角会被裁成透明黑像素，光波初期向心蓄力采样时会在底部左右圆角内侧拉出黑块。
    StarScheduleTheme(
        dynamicColor = wallpaper is WallpaperState.None,
        seedColor = seedColor,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                when (wallpaper) {
                    WallpaperState.None -> Unit
                    is WallpaperState.Ready -> WallpaperThumbnail(
                        path = wallpaper.localPath,
                        cacheKey = wallpaper.contentHash,
                        preferredTargetPx = maxOf(cardSizePx.width, cardSizePx.height),
                        modifier = Modifier.fillMaxSize(),
                    )
                    is WallpaperState.Generated -> GeneratedWallpaperBackground(
                        design = wallpaper.design,
                        preferredSizePx = cardSizePx,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (wallpaper.showsScrim) {
                    // 与课表主页一致：按壁纸遮罩设置决定是否叠 46% surface 遮罩。
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.46f)),
                    )
                }
                TimetableThumbnail(
                    preview = preview,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(PreviewCardContentInset),
                )
            }
        }
    }
}

private const val PreviewCardSweepAnticipationSec = 0.36f

/** 缩略网格：只画课程块，不放文字，课程块颜色与课表主页格子（primaryContainer）保持一致。 */
@Composable
private fun TimetableThumbnail(
    preview: TimetablePreview,
    modifier: Modifier = Modifier,
) {
    val columns = if (preview.hasWeekendCourses) 7 else 5
    val blockColor = MaterialTheme.colorScheme.primaryContainer

    Canvas(modifier = modifier) {
        val cellWidth = size.width / columns
        val cellHeight = size.height / THUMBNAIL_ROWS
        val gap = 1.dp.toPx()
        // 方块圆角与首页课表一致，不再按卡片外圆角做同心推导——
        // 窄列上同心算出来接近胶囊，和真实课表对不上。
        val blockCorner = CourseBlockCornerRadius.toPx()
        preview.blocks.forEach { block ->
            if (block.dayOfWeek > columns) return@forEach
            val top = (block.startPeriod - 1) * cellHeight
            if (top >= size.height) return@forEach
            val blockWidth = (cellWidth - gap * 2).coerceAtLeast(1f)
            val blockHeight = (cellHeight * block.periodCount - gap * 2).coerceAtLeast(1f)
            drawRoundRect(
                color = blockColor,
                topLeft = Offset((block.dayOfWeek - 1) * cellWidth + gap, top + gap),
                size = Size(blockWidth, blockHeight),
                cornerRadius = CornerRadius(
                    blockCorner.coerceAtMost(minOf(blockWidth, blockHeight) / 2f),
                ),
            )
        }
    }
}

@Composable
private fun NewTimetableCard(
    progress: Animatable<Float, AnimationVector1D>,
    maxWidth: Dp,
    maxHeight: Dp,
    corner: Dp,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .previewCardSize(progress, maxWidth, maxHeight)
            // clip 必须排在 clickable 前面：水波纹画在 clickable 那一层，
            // 顺序反了就是矩形的按压反馈盖在圆角卡片上。
            .clip(RoundedCornerShape(corner))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(corner),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            OpticalIcon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.timetable_settings_new),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 32.dp,
                // 卡片折叠时整块内容会被 graphicsLayer 缩小，这里按 1/缩放 抵消，
                // 让加号在屏幕上始终是同一个大小，不会越缩越小。
                modifier = Modifier
                    .graphicsLayer {
                        val fraction = progress.value.coerceIn(0f, 1f)
                        val cardScale =
                            lerp(maxWidth, PreviewCardCollapsedWidth, fraction) / maxWidth
                        scaleX = 1f / cardScale
                        scaleY = 1f / cardScale
                    },
            )
        }
    }
}

/**
 * 页宽随顶栏折叠变化，但取值发生在测量阶段（[PageSize.calculateMainAxisPageSize] 在 measure 里调用），
 * 所以 pager 不会因为折叠而重组。
 */
private class CollapsingPageSize(
    private val progress: Animatable<Float, AnimationVector1D>,
    private val expandedWidth: Dp,
    private val collapsedWidth: Dp,
) : PageSize {
    override fun Density.calculateMainAxisPageSize(
        availableSpace: Int,
        pageSpacing: Int,
    ): Int = lerp(expandedWidth, collapsedWidth, progress.value.coerceIn(0f, 1f)).roundToPx()
}

/**
 * 左右留白 = (视口宽 - 页宽) / 2，保证居中的一页始终在屏幕正中。
 * 同样把折叠进度的读取放到了测量阶段。
 */
private class CollapsingContentPadding(
    private val progress: Animatable<Float, AnimationVector1D>,
    private val viewportWidth: Dp,
    private val expandedWidth: Dp,
    private val collapsedWidth: Dp,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
        ((viewportWidth - currentWidth()) / 2).coerceAtLeast(16.dp)

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
        calculateLeftPadding(layoutDirection)

    override fun calculateTopPadding(): Dp = 0.dp

    override fun calculateBottomPadding(): Dp = 0.dp

    private fun currentWidth(): Dp =
        lerp(expandedWidth, collapsedWidth, progress.value.coerceIn(0f, 1f))
}

// 卡片圆角以「设备屏幕圆角」为准，这三个值负责缩放后的收口与取不到时的兜底。
private val PreviewCardFallbackCorner = 24.dp
private val PreviewCardMinCorner = 12.dp
private val PreviewCardMaxCorner = 36.dp

// 卡片内容区到卡片边缘的间距。留白加大一点，方块的小圆角才不会贴着卡片边缘显得突兀。
private val PreviewCardContentInset = 12.dp

// 预览卡占可用宽度的比例，高度按手机常见比例 9:19.5 推出来。
// 宽度主要由高度倒推，这里只做「别超过屏宽太多」的安全上限。
private const val PreviewCardWidthMaxFraction = 0.8f
private val PreviewCardMaxWidth = 280.dp

// 折叠跟随的时间常数（秒）：越小越贴手，越大越飘。0.08 大约是 5 帧的迟滞。
private const val PreviewFollowTimeConstant = 0.08f
private const val PreviewFollowEpsilon = 0.001f

// 第一帧没有上一帧可比，按 60fps 估一个 dt。
private const val PreviewFollowFrameFallback = 1f / 60f

// 卡片下方固定要占的高度：标题 20 + 标题与卡间距 8 + 卡与按钮间距 16 + 按钮 40 + 与设置间距 24，
// 再加上想露出来的行高（35dp）。
private val PreviewCardRowHeightPeek = 35.dp
private val PreviewCardBelowSpace =
    20.dp + 8.dp + 16.dp + 40.dp + 24.dp + PreviewCardRowHeightPeek

/** 极端窗口（横屏、分屏）下卡片也不至于被压没或糊成一条线。 */
private val PreviewCardMinWidth = 160.dp

// 顶栏完全收起后只定宽度，高度按 PreviewCardAspect 推出来（128dp 宽 ≈ 277dp 高）。
private val PreviewCardCollapsedWidth = 128.dp
private const val THUMBNAIL_ROWS = 12
