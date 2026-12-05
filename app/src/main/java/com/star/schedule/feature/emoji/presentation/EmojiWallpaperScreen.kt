package com.star.schedule.feature.emoji.presentation

import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SentimentSatisfied
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.AppButton
import com.star.schedule.core.designsystem.component.AppFilledTonalButton
import com.star.schedule.core.designsystem.component.AppTextButton
import com.star.schedule.core.designsystem.component.CompactPageTopBar
import com.star.schedule.core.designsystem.component.OpticalButtonDefaults
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.OpticalLabel
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.emoji.domain.EmojiPattern
import com.star.schedule.feature.emoji.domain.EmojiWallpaperColors
import com.star.schedule.feature.emoji.domain.EmojiWallpaperSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class EmojiEditorTab { EMOJI, PATTERN, COLOR }

@Composable
fun EmojiWallpaperRoute(
    viewModel: EmojiWallpaperViewModel,
    onBack: () -> Unit,
    onPrepared: (EmojiWallpaperSpec) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ready = state as? EmojiWallpaperUiState.Ready
    // 界面跟所选配色走：编辑页主题种子 = 当前配色的生成种子，
    // 明暗由壁纸底色决定（配色只有浅底/深底两档），不跟随系统，
    // 这样标题、底部卡片等前景元素在任何配色下都自带对比度。
    val seedColor = ready?.spec?.colors?.seedArgb?.let(::Color)
    val darkTheme = ready?.spec?.colors?.backgroundArgb
        ?.let { Color(it).luminance() < 0.5f }
        ?: isSystemInDarkTheme()
    StarScheduleTheme(
        darkTheme = darkTheme,
        dynamicColor = seedColor == null,
        seedColor = seedColor,
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val pickerFullMessage = stringResource(
            R.string.emoji_wallpaper_max_toast, EMOJI_WALLPAPER_MAX_EMOJIS,
        )
        LaunchedEffect(Unit) {
            viewModel.events.collect { event ->
                when (event) {
                    is EmojiWallpaperEvent.Prepared -> onPrepared(event.spec)
                    EmojiWallpaperEvent.PickerFull ->
                        snackbarHostState.showSnackbar(pickerFullMessage)
                }
            }
        }
        EmojiWallpaperScreen(
            state = state,
            snackbarHostState = snackbarHostState,
            onBack = onBack,
            onLucky = viewModel::lucky,
            onPreview = viewModel::preparePreview,
            onSelectPattern = viewModel::selectPattern,
            onScaleChange = viewModel::setScale,
            onSelectPalette = viewModel::selectPalette,
            onOpenPicker = viewModel::openPicker,
            onClosePicker = viewModel::closePicker,
            onSelectPickerGroup = viewModel::selectPickerGroup,
            onAddEmoji = viewModel::addEmoji,
            onRemoveEmoji = viewModel::removeEmoji,
            onClearEmojis = viewModel::clearEmojis,
            onConfirmPicker = viewModel::confirmPicker,
        )
    }
}

/**
 * 表情壁纸编辑页：整屏实时预览 + 顶部完成 + 底部卡片与三段页签。
 * 点 ✓ 把组合参数交给课表预览页走「应用」流程。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmojiWallpaperScreen(
    state: EmojiWallpaperUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onLucky: () -> Unit,
    onPreview: () -> Unit,
    onSelectPattern: (EmojiPattern) -> Unit,
    onScaleChange: (Float) -> Unit,
    onSelectPalette: (Int) -> Unit,
    onOpenPicker: () -> Unit,
    onClosePicker: () -> Unit,
    onSelectPickerGroup: (String) -> Unit,
    onAddEmoji: (String) -> Unit,
    onRemoveEmoji: (Int) -> Unit,
    onClearEmojis: () -> Unit,
    onConfirmPicker: () -> Unit,
) {
    val ready = state as? EmojiWallpaperUiState.Ready
    var tab by rememberSaveable { mutableStateOf(EmojiEditorTab.EMOJI) }
    val windowSize = LocalWindowInfo.current.containerSize

    // 选择器模式时返回键先退出选择器，不直接离开页面。
    BackHandler(enabled = ready?.pickerOpen == true, onBack = onClosePicker)

    Box(Modifier.fillMaxSize()) {
        if (ready != null) {
            EmojiWallpaperPreviewCanvas(
                spec = ready.spec,
                typeface = ready.typeface,
                width = windowSize.width,
                height = windowSize.height,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainer),
            )
        }

        // 顶栏与底部的对比度保护层：壁纸颜色随配色变化，
        // 标题和底部编辑控件直接压在画布上可能看不清。
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                        ),
                    ),
                ),
        )

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.navigationBarsPadding(),
                )
            },
            topBar = {
                CompactPageTopBar(
                    title = stringResource(R.string.emoji_wallpaper_title),
                    onBack = onBack,
                    containerColor = Color.Transparent,
                    actions = {
                        if (ready != null) {
                            AppButton(
                                text = stringResource(R.string.emoji_wallpaper_done),
                                onClick = {
                                    onPreview()
                                },
                                enabled = ready.emojis.isNotEmpty(),
                                shapes = ButtonDefaults.shapes(
                                    shape = RoundedCornerShape(50),
                                ),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (state) {
                    EmojiWallpaperUiState.Loading -> LoadingIndicator(
                        modifier = Modifier.align(Alignment.Center),
                    )
                    EmojiWallpaperUiState.LoadFailed -> Text(
                        text = stringResource(R.string.emoji_wallpaper_load_failed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    )
                    is EmojiWallpaperUiState.Ready -> Unit
                }
            }
        }

        if (ready != null) {
            BottomEditor(
                ready = ready,
                tab = tab,
                onTabChange = { tab = it },
                onLucky = onLucky,
                onSelectPattern = onSelectPattern,
                onScaleChange = onScaleChange,
                onSelectPalette = onSelectPalette,
                onOpenPicker = onOpenPicker,
                onSelectPickerGroup = onSelectPickerGroup,
                onAddEmoji = onAddEmoji,
                onRemoveEmoji = onRemoveEmoji,
                onClearEmojis = onClearEmojis,
                onConfirmPicker = onConfirmPicker,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }
}

// ---------- 底部编辑区 ----------

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BottomEditor(
    ready: EmojiWallpaperUiState.Ready,
    tab: EmojiEditorTab,
    onTabChange: (EmojiEditorTab) -> Unit,
    onLucky: () -> Unit,
    onSelectPattern: (EmojiPattern) -> Unit,
    onScaleChange: (Float) -> Unit,
    onSelectPalette: (Int) -> Unit,
    onOpenPicker: () -> Unit,
    onSelectPickerGroup: (String) -> Unit,
    onAddEmoji: (String) -> Unit,
    onRemoveEmoji: (Int) -> Unit,
    onClearEmojis: () -> Unit,
    onConfirmPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val emojiListState = rememberLazyListState()
    val patternScrollState = rememberScrollState()
    val colorGridState = rememberLazyGridState()

    Column(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AnimatedContent(
            targetState = ready.pickerOpen,
            transitionSpec = { fadeIn(fadeSpec) togetherWith fadeOut(fadeSpec) },
            label = "emojiEditorPicker",
        ) { pickerOpen ->
            if (pickerOpen) {
                EmojiPickerPanel(
                    ready = ready,
                    onSelectPickerGroup = onSelectPickerGroup,
                    onAddEmoji = onAddEmoji,
                    onRemoveEmoji = onRemoveEmoji,
                    onClearEmojis = onClearEmojis,
                    onConfirmPicker = onConfirmPicker,
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppFilledTonalButton(
                        text = stringResource(R.string.emoji_wallpaper_lucky),
                        onClick = onLucky,
                        leadingIcon = Icons.Rounded.Lightbulb,
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        when (tab) {
                            EmojiEditorTab.EMOJI -> EmojiTabContent(
                                ready = ready,
                                listState = emojiListState,
                                onEdit = onOpenPicker,
                            )
                            EmojiEditorTab.PATTERN -> PatternTabContent(
                                ready = ready,
                                onSelectPattern = onSelectPattern,
                                onScaleChange = onScaleChange,
                                scrollState = patternScrollState,
                            )
                            EmojiEditorTab.COLOR -> ColorTabContent(
                                ready = ready,
                                gridState = colorGridState,
                                onSelectPalette = onSelectPalette,
                            )
                        }
                    }
                    EditorTabRow(tab = tab, onTabChange = onTabChange)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditorTabRow(
    tab: EmojiEditorTab,
    onTabChange: (EmojiEditorTab) -> Unit,
) {
    val tabs = EmojiEditorTab.entries
    Row(
        horizontalArrangement = Arrangement.spacedBy(
            ButtonGroupDefaults.ConnectedSpaceBetween,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        tabs.forEachIndexed { index, item ->
            ToggleButton(
                checked = tab == item,
                onCheckedChange = { onTabChange(item) },
                buttonSize = ToggleButtonSize.Small,
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    tabs.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = OpticalButtonDefaults.connectedButtonContentPadding(
                    index = index,
                    count = tabs.size,
                    baseHorizontal = 12.dp,
                    vertical = 0.dp,
                ),
                modifier = Modifier.weight(1f),
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            ) {
                OpticalLabel(
                    text = stringResource(
                        when (item) {
                            EmojiEditorTab.EMOJI -> R.string.emoji_wallpaper_tab_emoji
                            EmojiEditorTab.PATTERN -> R.string.emoji_wallpaper_tab_pattern
                            EmojiEditorTab.COLOR -> R.string.emoji_wallpaper_tab_color
                        },
                    ),
                )
            }
        }
    }
}

// ---------- 表情页签 ----------

@Composable
private fun EmojiTabContent(
    ready: EmojiWallpaperUiState.Ready,
    listState: LazyListState,
    onEdit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(
                items = ready.emojis,
                key = { index, emoji -> "$index:$emoji" },
                contentType = { _, _ -> "selectedEmoji" },
            ) { _, emoji ->
                EmojiGlyph(
                    emoji = emoji,
                    typeface = ready.typeface,
                    size = 26.sp,
                )
            }
        }
        Text(
            text = stringResource(
                R.string.emoji_wallpaper_selected_count,
                ready.emojis.size,
                EMOJI_WALLPAPER_MAX_EMOJIS,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AppTextButton(
            text = stringResource(R.string.emoji_wallpaper_edit_emoji),
            onClick = onEdit,
        )
    }
}

// ---------- 图案页签 ----------

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PatternTabContent(
    ready: EmojiWallpaperUiState.Ready,
    onSelectPattern: (EmojiPattern) -> Unit,
    onScaleChange: (Float) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    val density = LocalDensity.current
    val sliderState = remember { SliderState(value = ready.scale, steps = 23) }
    LaunchedEffect(ready.scale) {
        if (sliderState.value != ready.scale) {
            sliderState.value = ready.scale
        }
    }
    val thumbSize = 56.dp
    val thumbPx = with(density) { thumbSize.toPx().toInt() }

    // 缩放行的 IconButton 自带 12dp 视觉内缩：外层边距按 16dp 目标反推，
    // 让缩略图行与 ± 图标字形到卡片边缘的距离四边一致。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 16.dp, end = 4.dp, bottom = 0.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            EmojiPattern.entries.forEach { pattern ->
                PatternThumbnail(
                    pattern = pattern,
                    ready = ready,
                    thumbPx = thumbPx,
                    thumbSize = thumbSize,
                    selected = ready.pattern == pattern,
                    onClick = { onSelectPattern(pattern) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { onScaleChange(ready.scale - 1f / 24f) },
                enabled = ready.scale > 0f,
            ) {
                OpticalIcon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = stringResource(
                        R.string.emoji_wallpaper_scale_decrease,
                    ),
                )
            }
            Slider(
                state = sliderState,
                onValueChange = onScaleChange,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { onScaleChange(ready.scale + 1f / 24f) },
                enabled = ready.scale < 1f,
            ) {
                OpticalIcon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(
                        R.string.emoji_wallpaper_scale_increase,
                    ),
                )
            }
        }
    }
}

/** 图案缩略图：用当前表情 + 中性色离屏绘制并缓存，避免滑动缩放条或重绘时阻塞主线程。 */
@Composable
private fun PatternThumbnail(
    pattern: EmojiPattern,
    ready: EmojiWallpaperUiState.Ready,
    thumbPx: Int,
    thumbSize: Dp,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val background = MaterialTheme.colorScheme.surfaceContainerHighest
    val emojiColor = MaterialTheme.colorScheme.onSurface
    val label = stringResource(pattern.nameRes)
    val spec = remember(ready.emojis, pattern, ready.scale, background, emojiColor, ready.seed) {
        EmojiWallpaperSpec(
            emojis = ready.emojis,
            pattern = pattern,
            scale = ready.scale,
            colors = EmojiWallpaperColors(background.toArgb(), emojiColor.toArgb(), 0),
            seed = ready.seed,
        )
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        EmojiWallpaperPreviewCanvas(
            spec = spec,
            typeface = ready.typeface,
            width = thumbPx,
            height = thumbPx,
            modifier = Modifier
                .size(thumbSize)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .semantics { contentDescription = label }
                .then(
                    if (selected) {
                        Modifier.border(
                            width = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(12.dp),
                        )
                    } else {
                        Modifier
                    },
                ),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/**
 * 编辑页实时预览与图案缩略图共用的离屏画布：
 * 后台线程绘制并写入进程级 LRU 缓存；拖动滑杆或切换参数期间保留上一帧直至新位图就绪，
 * 既不阻塞主线程，也不会出现白屏闪烁。
 */
@Composable
private fun EmojiWallpaperPreviewCanvas(
    spec: EmojiWallpaperSpec,
    typeface: Typeface,
    width: Int,
    height: Int,
    modifier: Modifier = Modifier,
) {
    val cached = remember(spec, width, height, typeface) {
        peekCachedEmojiWallpaper(spec, width, height, typeface)
    }
    val bitmap by produceState<Bitmap?>(
        initialValue = cached,
        key1 = spec,
        key2 = width,
        key3 = height,
    ) {
        val hit = peekCachedEmojiWallpaper(spec, width, height, typeface)
        if (hit != null) {
            value = hit
            return@produceState
        }
        val rendered = withContext(Dispatchers.Default) {
            renderOrGetEmojiWallpaper(spec, width, height, typeface)
        }
        if (rendered != null) {
            value = rendered
        }
    }
    val displayBitmap = cached ?: bitmap
    Box(modifier.background(Color(spec.colors.backgroundArgb))) {
        if (displayBitmap != null) {
            val imageBitmap = remember(displayBitmap) { displayBitmap.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// ---------- 颜色页签 ----------

@Composable
private fun ColorTabContent(
    ready: EmojiWallpaperUiState.Ready,
    gridState: LazyGridState,
    onSelectPalette: (Int) -> Unit,
) {
    // 高度 = 两行色板 96 + 行距 8 + 上下各 16 内边距，四边视觉边距一致。
    LazyHorizontalGrid(
        state = gridState,
        rows = GridCells.Fixed(2),
        modifier = Modifier
            .fillMaxWidth()
            .height(136.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        itemsIndexed(
            items = ready.palettes,
            key = { index, colors -> "$index:${colors.backgroundArgb}:${colors.emojiArgb}" },
            contentType = { _, _ -> "palette" },
        ) { index, colors ->
            val selected = index == ready.paletteIndex
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color(colors.backgroundArgb))
                    .clickable { onSelectPalette(index) }
                    .then(
                        if (selected) {
                            Modifier.border(
                                width = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                            )
                        } else {
                            Modifier.border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape,
                            )
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                OpticalIcon(
                    imageVector = Icons.Rounded.SentimentSatisfied,
                    contentDescription = stringResource(
                        R.string.emoji_wallpaper_color_option, index + 1,
                    ),
                    tint = Color(colors.emojiArgb),
                    size = 22.dp,
                )
            }
        }
    }
}

private val EmojiPattern.nameRes: Int
    get() = when (this) {
        EmojiPattern.MOSAIC -> R.string.emoji_pattern_mosaic
        EmojiPattern.LOTUS -> R.string.emoji_pattern_lotus
        EmojiPattern.STACK -> R.string.emoji_pattern_stack
        EmojiPattern.SCATTER -> R.string.emoji_pattern_scatter
        EmojiPattern.PRISM -> R.string.emoji_pattern_prism
    }

/**
 * 用下载的 Noto Emoji 字体画表情：
 * 关掉 EmojiSupportMatch 防止 EmojiCompat 换成彩色表情。
 */
@Composable
internal fun EmojiGlyph(
    emoji: String,
    typeface: Typeface,
    size: TextUnit,
    modifier: Modifier = Modifier,
) {
    val fontFamily = remember(typeface) {
        FontFamily(androidx.compose.ui.text.font.Typeface(typeface))
    }
    Text(
        text = emoji,
        fontSize = size,
        fontFamily = fontFamily,
        style = TextStyle(
            platformStyle = PlatformTextStyle(
                emojiSupportMatch = EmojiSupportMatch.None,
            ),
        ),
        modifier = modifier,
    )
}
