package com.star.schedule.feature.timetable.presentation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.AppTextButton
import com.star.schedule.core.designsystem.component.OpticalIconSlot
import com.star.schedule.core.designsystem.component.CompactPageTopBar
import com.star.schedule.core.designsystem.component.CookieActionButton
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.SettingChevron
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.feature.settings.presentation.SettingsGroup
import com.star.schedule.feature.settings.presentation.SettingsListItem
import com.star.schedule.feature.timetable.presentation.components.StartDatePickerSheet
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun ManualCreateTimetableRoute(
    viewModel: ManualCreateTimetableViewModel,
    onBack: () -> Unit,
    onCreated: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    ManualCreateTimetableScreen(
        state = state,
        onBack = onBack,
        onNameChange = viewModel::onNameChange,
        onStartDateChange = viewModel::onStartDateChange,
        onCreate = viewModel::create,
        onCreated = onCreated,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ManualCreateTimetableScreen(
    state: ManualCreateUiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onStartDateChange: (LocalDate) -> Unit,
    onCreate: () -> Unit,
    onCreated: () -> Unit,
) {
    val navigationBarInset = navigationBarBottomInset()
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showNameDialog by rememberSaveable { mutableStateOf(false) }
    val created = state.createdTimetableId != null

    // 提交编排与 WakeUp 导入页共用同一种时间轴：箭头先从按钮里飞走，
    // 表单行依次飞向按钮收缩消失，按钮再飞到屏幕中心开始变形。
    // 若创建成功后发生横竖屏旋转重建，本轮组合未跑过出场编排，直接落到终态并收尾退出。
    val exitProgress = remember { Animatable(if (created) 1f else 0f) }
    var playedExitInThisComposition by remember { mutableStateOf(false) }
    LaunchedEffect(state.creating) {
        if (state.creating && !created) {
            playedExitInThisComposition = true
            exitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = EXIT_MILLIS, easing = LinearEasing),
            )
        }
    }
    LaunchedEffect(created) {
        if (created && !playedExitInThisComposition) {
            delay(SUCCESS_HOLD_MILLIS)
            onCreated()
        }
    }
    // 从下往上错峰：离按钮近的行先收进去，上面的行后飞，经过的已经是空位；
    // 反过来上先行的话，飞行中的行会从还停着的下一行身上碾过去，看着是重叠。
    fun rowExit(index: Int): Float = exitProgress.value
        .segment(
            ROW_EXIT_START + (ROW_COUNT - 1 - index) * ROW_STAGGER,
            ROW_EXIT_END + (ROW_COUNT - 1 - index) * ROW_STAGGER,
        )
        .accelerate()
    val nameExit = rowExit(0)
    val dateExit = rowExit(1)
    val arrowExit = exitProgress.value.segment(0f, ARROW_EXIT_END).accelerate()
    val buttonMove = exitProgress.value.segment(BUTTON_MOVE_START, BUTTON_MOVE_END).decelerate()

    // 和 WakeUp 一致：按钮飞到屏幕中心之后才交出形状开始变形。之前这段时间
    // enabled 已经是 false，靠 busy 把底色钉在品牌色上，不能淡成禁用灰。
    val loading = state.creating &&
        (!created || playedExitInThisComposition) &&
        exitProgress.value >= LOADING_START

    // 勾弹出来后停一拍再离开页面，让人看清"成了"（同 WakeUp 的 SUCCESS_HOLD_MILLIS）。
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(settled) {
        if (settled) {
            delay(SUCCESS_HOLD_MILLIS)
            onCreated()
        }
    }

    // 按钮位移的终点是屏幕正中心。两个中心都在 root 坐标系里取，只在布局阶段写一次，
    // 后面的位移全部在 offset / graphicsLayer 里读，不触发重组。
    val windowSize = LocalWindowInfo.current.containerSize
    val screenCenter = Offset(windowSize.width / 2f, windowSize.height / 2f)
    var nameRowCenter by remember { mutableStateOf(Offset.Zero) }
    var dateRowCenter by remember { mutableStateOf(Offset.Zero) }
    var buttonCenter by remember { mutableStateOf(Offset.Zero) }

    // 和软件更新页一致：CompactPageTopBar + pinnedScrollBehavior，顶栏始终最小。
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CompactPageTopBar(
                title = stringResource(R.string.new_timetable_manual_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = PageContentTopSpacing + 8.dp),
            ) {
                SettingsGroup {
                    SettingsListItem(
                        title = stringResource(R.string.manual_create_name_label),
                        supporting = state.name.ifBlank {
                            stringResource(R.string.manual_create_name_hint)
                        },
                        onClick = { showNameDialog = true },
                        shapeIndex = 0,
                        shapeCount = 2,
                        leading = { OpticalIconSlot(Icons.Rounded.Edit) },
                        trailing = { SettingChevron() },
                        modifier = Modifier
                            .onGloballyPositioned { nameRowCenter = it.centerInRoot() }
                            // 顺序不能反：graphicsLayer 在外层，blur 的离屏缓冲才不会
                            // 把飞出原矩形的内容裁掉（同 WakeUp 输入框的处理）。
                            .graphicsLayer {
                                val delta = (buttonCenter - nameRowCenter) * nameExit
                                translationX = delta.x
                                translationY = delta.y
                                val shrink = 1f - ROW_SHRINK * nameExit
                                scaleX = shrink
                                scaleY = shrink
                                alpha = 1f - nameExit
                            }
                            // 模糊半径只能给具体 dp，必须参与重组。
                            .blur(
                                radius = ROW_BLUR * nameExit,
                                edgeTreatment = BlurredEdgeTreatment.Unbounded,
                            ),
                    )
                    SettingsListItem(
                        title = stringResource(R.string.manual_create_date_label),
                        supporting = state.startDate.toString(),
                        onClick = { showDatePicker = true },
                        shapeIndex = 1,
                        shapeCount = 2,
                        leading = { OpticalIconSlot(Icons.Rounded.CalendarMonth) },
                        trailing = { SettingChevron() },
                        modifier = Modifier
                            .onGloballyPositioned { dateRowCenter = it.centerInRoot() }
                            .graphicsLayer {
                                val delta = (buttonCenter - dateRowCenter) * dateExit
                                translationX = delta.x
                                translationY = delta.y
                                val shrink = 1f - ROW_SHRINK * dateExit
                                scaleX = shrink
                                scaleY = shrink
                                alpha = 1f - dateExit
                            }
                            .blur(
                                radius = ROW_BLUR * dateExit,
                                edgeTreatment = BlurredEdgeTreatment.Unbounded,
                            ),
                    )
                }
            }

            // 与 WakeUp 导入页同款：悬浮在内容之上的饼干形主按钮，先飞到屏幕中心，
            // 再开始变形旋转，成功染绿弹勾，收尾后离开页面。
            CookieActionButton(
                onClick = onCreate,
                actionContentDescription = stringResource(R.string.manual_create_create),
                enabled = state.name.isNotBlank() && !state.creating,
                busy = state.creating,
                loading = loading,
                settling = created,
                success = created,
                arrowOffsetX = ARROW_FLY * arrowExit,
                arrowAlpha = 1f - arrowExit,
                onSettled = { settled = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 48.dp + navigationBarInset)
                    .onGloballyPositioned { buttonCenter = it.centerInRoot() }
                    // offset 写在 observer 之后：上报的是移动前的位置，终点才是稳定的。
                    .offset {
                        IntOffset(
                            x = ((screenCenter.x - buttonCenter.x) * buttonMove).roundToInt(),
                            y = ((screenCenter.y - buttonCenter.y) * buttonMove).roundToInt(),
                        )
                    },
            )

            // 挡板：提交编排期间盖在内容上，让事件到不了表单行和飞行中的按钮。
            // graphicsLayer 的位移会连触摸区域一起搬，没有它飞行途中点按钮等于点表单行。
            // 只盖内容区——顶栏返回键在 Scaffold 槽位里，加载再久也退得出去。
            if (state.creating) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) },
                )
            }

        }
    }

    if (showNameDialog) {
        NameInputDialog(
            initial = state.name,
            onDismiss = { showNameDialog = false },
            onConfirm = { name ->
                onNameChange(name)
                showNameDialog = false
            },
        )
    }

    if (showDatePicker) {
        StartDatePickerSheet(
            title = stringResource(R.string.manual_create_date_label),
            initialDate = state.startDate,
            onDateChange = onStartDateChange,
            onDismiss = { showDatePicker = false },
            onConfirm = { showDatePicker = false },
        )
    }
}

@Composable
private fun NameInputDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_create_name_label)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text(stringResource(R.string.manual_create_name_hint)) },
                singleLine = true,
            )
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.action_confirm),
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
        },
    )
}

/** 退出编排总时长：与 WakeUp 的 SUBMIT_MILLIS 一致，ViewModel 等它播完才落库。 */
private const val EXIT_MILLIS = 900

/** 表单行开始退场的时刻：先给箭头一拍离场时间，行再出发（同 WakeUp 的 fieldExit）。 */
private const val ROW_EXIT_START = 0.16f

/** 行退场在时间轴上的终点份额；行与行用 [ROW_STAGGER] 错峰。 */
private const val ROW_EXIT_END = 0.58f
private const val ROW_COUNT = 2
private const val ROW_STAGGER = 0.08f

/** 行飞向按钮时缩小的比例量（同 WakeUp 输入框的 FIELD_SHRINK，收至约一半大小）。 */
private const val ROW_SHRINK = 0.55f

/** 行飞向按钮途中糊到的最大半径（同 WakeUp 的 FIELD_BLUR）。 */
private val ROW_BLUR = 18.dp

/** 箭头在时间轴上的终点份额：点击后立刻出发，给操作一个即时反馈。 */
private const val ARROW_EXIT_END = 0.20f

/** 按钮飞向屏幕中心的时间区间，减速停稳之后才交出形状开始变形。 */
private const val BUTTON_MOVE_START = 0.50f
private const val BUTTON_MOVE_END = 0.86f

/** 时间轴上「按钮到位、开始变形」的位置（同 WakeUp 的 LOADING_START）。 */
private const val LOADING_START = 0.86f

/** 勾弹出来之后停留的时长（同 WakeUp 的 SUCCESS_HOLD_MILLIS）。 */
private const val SUCCESS_HOLD_MILLIS = 420L

/** 箭头在按钮内部向右滑出的距离，滑出边界被形状 clip 裁掉。 */
private val ARROW_FLY = 56.dp

/**
 * 把主时间轴上的 `[start, end]` 区间映射成 0..1，区间外截断成 0 / 1。
 *
 * 这样多条动作共享一个 `Animatable`，加减动作只改区间，不用重排时长总和。
 */
private fun Float.segment(start: Float, end: Float): Float =
    ((this - start) / (end - start)).coerceIn(0f, 1f)

/** 离场用加速曲线：起步慢、越走越快，像是被"抽走"。 */
private fun Float.accelerate(): Float = FastOutLinearInEasing.transform(this)

/** 位移用减速曲线：起步快、稳稳停住。 */
private fun Float.decelerate(): Float = FastOutSlowInEasing.transform(this)

/** 控件在 root 坐标系里的中心点。 */
private fun LayoutCoordinates.centerInRoot(): Offset {
    val origin = positionInRoot()
    return Offset(origin.x + size.width / 2f, origin.y + size.height / 2f)
}
