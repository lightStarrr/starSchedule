package com.star.schedule.feature.settings.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.skydoves.colorpicker.compose.BrightnessSlider
import com.github.skydoves.colorpicker.compose.ColorPickerController
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.star.schedule.R
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.core.designsystem.component.AppButton
import com.star.schedule.core.designsystem.component.AppTag
import com.star.schedule.core.designsystem.component.AppTextButton
import com.star.schedule.core.designsystem.component.MainSwitchBar
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.PageTopBar
import com.star.schedule.feature.settings.domain.TimetableSummary
import com.star.schedule.platform.notification.FlymeLiveTemplate
import com.star.schedule.platform.notification.NotificationPermissionGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ReminderSettingsRoute(
    viewModel: ReminderSettingsViewModel,
    onBack: () -> Unit,
    onRequestNotificationPermission: ((String, () -> Unit) -> Unit),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ReminderSettingsScreen(
        state = state,
        onBack = onBack,
        onReminderEnabledChange = { enabled ->
            if (enabled) {
                onRequestNotificationPermission(NotificationPermissionGate.ACTION_ENABLE_REMINDER) {
                    viewModel.setReminderEnabled(true)
                }
            } else {
                viewModel.setReminderEnabled(false)
            }
        },
        onNotifyOnlyFirstChange = viewModel::setNotifyOnlyForFirstContinuousClass,
        onImportLiveIcon = viewModel::importLiveCapsuleIcon,
        onClearLiveIcon = viewModel::clearLiveCapsuleIcon,
        onLiveCapsuleBgColorChange = viewModel::setLiveCapsuleBgColor,
        onLiveTemplateChange = viewModel::setLiveNotificationTemplate,
        onSendTestNotification = {
            onRequestNotificationPermission(
                NotificationPermissionGate.ACTION_SEND_TEST_NOTIFICATION,
                viewModel::sendTestNotification,
            )
        },
        onScheduleTestReminder = {
            onRequestNotificationPermission(
                NotificationPermissionGate.ACTION_SCHEDULE_TEST_REMINDER,
                viewModel::scheduleTestReminder,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReminderSettingsScreen(
    state: ReminderSettingsUiState,
    onBack: () -> Unit,
    onReminderEnabledChange: (Boolean) -> Unit,
    onNotifyOnlyFirstChange: (Boolean) -> Unit,
    onImportLiveIcon: suspend (String) -> Result<Unit>,
    onClearLiveIcon: () -> Unit,
    onLiveCapsuleBgColorChange: (String) -> Unit,
    onLiveTemplateChange: (String) -> Unit,
    onSendTestNotification: () -> Unit,
    onScheduleTestReminder: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val currentTimetable = state.currentTimetable
    val liveTemplate = FlymeLiveTemplate.fromPref(state.liveNotificationTemplate)
    val savedColor = remember(state.liveCapsuleBgColor) {
        runCatching { state.liveCapsuleBgColor?.let { Color(android.graphics.Color.parseColor(it)) } }
            .getOrNull()
            ?: Color(0xFFFFE082)
    }
    var selectedColor by rememberSaveable(
        state.liveCapsuleBgColor,
        stateSaver = ColorArgbSaver,
    ) {
        mutableStateOf(savedColor)
    }
    var showColorPicker by rememberSaveable { mutableStateOf(false) }
    var showTemplatePicker by rememberSaveable { mutableStateOf(false) }
    val colorPickerController = remember { ColorPickerController() }
    val colorSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val templateSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val liveIconBitmap by produceState<Bitmap?>(null, state.liveCapsuleIconPath) {
        value = withContext(Dispatchers.IO) {
            state.liveCapsuleIconPath?.let { BitmapFactory.decodeFile(it) }
        }
    }
    val liveIconPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            onImportLiveIcon(uri.toString())
                .onSuccess {
                    Toast.makeText(
                        context,
                        R.string.notification_icon_updated,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                .onFailure { error ->
                    Toast.makeText(
                        context,
                        context.getString(
                            R.string.notification_icon_update_failed,
                            error.message ?: context.getString(R.string.error_unknown),
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                }
        }
    }

    val rows = reminderDetailRows(state.liveCapsuleCustomizationAvailable).detailPositions()
        .associateBy { it.row }
    val navigationBarInset = navigationBarBottomInset()
    val animationsEnabled = rememberAnimationsEnabled()
    // 进页面时已开启提醒则直接落位，只有用户主动切换总开关时才播放展开动画（与 AI 设置页一致）。
    var userToggledReminder by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        // 让列表能滑到手势条下面，避免手势条后面留一条纯背景的带子。
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PageTopBar(
                title = stringResource(R.string.reminder_toggle_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Box(modifier = Modifier.fillMaxSize()) {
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
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            MainSwitchBar(
                                title = stringResource(R.string.reminder_switch_label),
                                checked = state.reminderEnabled,
                                enabled = currentTimetable != null,
                                onCheckedChange = { enabled ->
                                    userToggledReminder = true
                                    onReminderEnabledChange(enabled)
                                },
                            )
                            Text(
                                text = reminderSupportingText(currentTimetable),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    start = 20.dp,
                                    top = 10.dp,
                                    end = 20.dp,
                                ),
                            )
                        }
                    }

                    // 两个分组放进同一个 AnimatedVisibility(expandFrom = Top)：
                    // 内部坐标固定在 y = 0，仅底部裁剪线自顶向下平滑揭开，
                    // 避免拆成两个 LazyColumn item 后上方高度逐像素取整推挤下方卡片造成文字边缘频闪。
                    item(key = "reminder_details") {
                        AnimatedVisibility(
                            visible = state.reminderEnabled,
                            enter = reminderDetailEnter(
                                userToggledReminder = userToggledReminder,
                                animationsEnabled = animationsEnabled,
                            ),
                            exit = reminderDetailExit(animationsEnabled = animationsEnabled),
                        ) {
                            Column {
                                SettingsGroup {
                                    val firstPosition = rows.getValue(ReminderDetailRow.OnlyFirst)
                                    SettingsSwitchItem(
                                        title = stringResource(R.string.only_first_continuous_title),
                                        supporting = stringResource(R.string.only_first_continuous_support),
                                        checked = state.notifyOnlyForFirstContinuousClass,
                                        onCheckedChange = onNotifyOnlyFirstChange,
                                        shapeIndex = firstPosition.index,
                                        shapeCount = firstPosition.count,
                                    )
                                    val iconPosition = rows.getValue(ReminderDetailRow.Icon)
                                    SettingsListItem(
                                        title = stringResource(R.string.notification_icon_title),
                                        supporting = stringResource(
                                            if (state.liveCapsuleIconPath == null) {
                                                R.string.notification_icon_subtitle_empty
                                            } else {
                                                R.string.notification_icon_subtitle_set
                                            },
                                        ),
                                        onClick = { liveIconPicker.launch(arrayOf("image/*")) },
                                        shapeIndex = iconPosition.index,
                                        shapeCount = iconPosition.count,
                                        trailing = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                val iconImage = liveIconBitmap?.let { bmp ->
                                                    remember(bmp) { bmp.asImageBitmap() }
                                                }
                                                if (iconImage != null) {
                                                    Image(
                                                        bitmap = iconImage,
                                                        contentDescription = null,
                                                        modifier = Modifier
                                                            .size(36.dp)
                                                            .clip(MaterialTheme.shapes.small),
                                                        contentScale = ContentScale.Crop,
                                                    )
                                                } else {
                                                    OpticalIcon(
                                                        painter = painterResource(R.drawable.ic_logo),
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                                if (state.liveCapsuleIconPath != null) {
                                                    IconButton(onClick = onClearLiveIcon) {
                                                        OpticalIcon(
                                                            imageVector = Icons.Rounded.Close,
                                                            contentDescription = stringResource(
                                                                R.string.action_reset_default,
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                    )
                                    if (state.liveCapsuleCustomizationAvailable) {
                                        val colorPosition = rows[ReminderDetailRow.CapsuleColor]
                                        val templatePosition = rows[ReminderDetailRow.Template]
                                        if (colorPosition != null && templatePosition != null) {
                                            SettingsListItem(
                                                title = stringResource(R.string.live_capsule_bg_title),
                                                supporting = stringResource(R.string.live_capsule_bg_support),
                                                onClick = {
                                                    selectedColor = savedColor
                                                    colorPickerController.wheelColor = savedColor
                                                    showColorPicker = true
                                                },
                                                shapeIndex = colorPosition.index,
                                                shapeCount = colorPosition.count,
                                                trailing = {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(width = 48.dp, height = 24.dp)
                                                            .background(savedColor, MaterialTheme.shapes.small)
                                                            .border(
                                                                1.dp,
                                                                MaterialTheme.colorScheme.primary,
                                                                MaterialTheme.shapes.small,
                                                            ),
                                                    )
                                                },
                                            )
                                            SettingsListItem(
                                                title = stringResource(R.string.live_notification_template_title),
                                                supporting = stringResource(liveTemplate.descriptionRes),
                                                onClick = { showTemplatePicker = true },
                                                shapeIndex = templatePosition.index,
                                                shapeCount = templatePosition.count,
                                                trailing = {
                                                    Text(
                                                        text = stringResource(liveTemplate.titleRes),
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.height(24.dp))
                                // 测试行跟在详细选项后面，同样随总开关整块显隐。
                                SettingsGroup {
                                    SettingsActionItem(
                                        title = stringResource(R.string.notification_test_title),
                                        supporting = stringResource(R.string.notification_test_support_instant),
                                        onClick = onSendTestNotification,
                                        shapeIndex = 0,
                                        shapeCount = 2,
                                    )
                                    SettingsActionItem(
                                        title = stringResource(R.string.notification_test_title),
                                        supporting = stringResource(R.string.notification_test_support_delayed),
                                        onClick = onScheduleTestReminder,
                                        shapeIndex = 1,
                                        shapeCount = 2,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showColorPicker) {
        val initialPickerColor = remember { selectedColor }
        ModalBottomSheet(
            onDismissRequest = { showColorPicker = false },
            sheetState = colorSheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.color_picker_title), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                ColorPreview(selectedColor)
                HsvColorPicker(
                    modifier = Modifier.size(280.dp),
                    controller = colorPickerController,
                    initialColor = initialPickerColor,
                    onColorChanged = { selectedColor = it.color },
                )
                BrightnessSlider(
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    controller = colorPickerController,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AppTextButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = { showColorPicker = false },
                    )
                    AppButton(
                        text = stringResource(R.string.action_confirm),
                        onClick = {
                            val colorHex = "#${selectedColor.toArgb().toUInt().toString(16).takeLast(6).uppercase()}"
                            onLiveCapsuleBgColorChange(colorHex)
                            showColorPicker = false
                        },
                    )
                }
            }
        }
    }

    if (showTemplatePicker) {
        ModalBottomSheet(
            onDismissRequest = { showTemplatePicker = false },
            sheetState = templateSheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.live_notification_template_picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                FlymeLiveTemplate.entries.forEach { template ->
                    FlymeTemplateOption(
                        template = template,
                        selected = template == liveTemplate,
                        customIcon = liveIconBitmap,
                        onSelect = {
                            onLiveTemplateChange(template.prefValue)
                            scope.launch { templateSheetState.hide() }
                                .invokeOnCompletion {
                                    if (!templateSheetState.isVisible) showTemplatePicker = false
                                }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun reminderSupportingText(timetable: TimetableSummary?): String = timetable?.let {
    stringResource(R.string.reminder_toggle_support, it.name, it.reminderTime)
} ?: stringResource(R.string.settings_reminder_requires_timetable)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColorPreview(color: Color) {
    val contentColor = if (color.luminance() > 0.7f) Color.Black else Color.White
    AppTag(
        text = stringResource(R.string.color_preview_sample),
        leadingIcon = Icons.Rounded.Notifications,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = color,
        contentColor = contentColor,
        textStyle = MaterialTheme.typography.bodyMedium,
        baseHorizontalPadding = 14.dp,
        verticalPadding = 8.dp,
    )
}

@Composable
private fun FlymeTemplateOption(
    template: FlymeLiveTemplate,
    selected: Boolean,
    customIcon: Bitmap?,
    onSelect: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onSelect,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(template.titleRes), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(template.descriptionRes),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selected) OpticalIcon(Icons.Rounded.Check, contentDescription = null)
            }
            Spacer(Modifier.height(12.dp))
            FlymeTemplatePreview(template, customIcon)
        }
    }
}

@Composable
private fun FlymeTemplatePreview(template: FlymeLiveTemplate, customIcon: Bitmap?) {
    val context = LocalContext.current
    val sampleCourse = stringResource(R.string.sample_course)
    val sampleLocation = stringResource(R.string.sample_location)

    @Composable
    fun PreviewCard(label: String, layoutRes: Int) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    factory = { ctx -> android.view.LayoutInflater.from(ctx).inflate(layoutRes, null) },
                    update = { view ->
                        view.findViewById<android.widget.TextView>(R.id.live_title)?.text = sampleCourse
                        view.findViewById<android.widget.TextView>(R.id.live_time)?.text = "10:00"
                        view.findViewById<android.widget.TextView>(R.id.location)?.text = sampleLocation
                        view.findViewById<android.widget.ImageView>(R.id.live_icon)?.let { icon ->
                            if (customIcon != null) icon.setImageBitmap(customIcon)
                            else icon.setImageDrawable(
                                ContextCompat.getDrawable(context, R.drawable.star),
                            )
                        }
                    },
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PreviewCard(stringResource(R.string.template_label_upcoming), template.ongoingLayout)
        PreviewCard(stringResource(R.string.template_label_finished), template.finishedLayout)
    }
}

private fun reminderDetailEnter(
    userToggledReminder: Boolean,
    animationsEnabled: Boolean,
): EnterTransition = if (userToggledReminder && animationsEnabled) {
    expandVertically(expandFrom = Alignment.Top) + fadeIn()
} else {
    EnterTransition.None
}

private fun reminderDetailExit(animationsEnabled: Boolean): ExitTransition =
    if (animationsEnabled) {
        shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
    } else {
        ExitTransition.None
    }

private val ColorArgbSaver = Saver<Color, Int>(
    save = { it.toArgb() },
    restore = { Color(it) },
)
