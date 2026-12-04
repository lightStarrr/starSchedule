package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.star.schedule.R
import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import com.star.schedule.feature.timetable.domain.CourseRules
import com.star.schedule.feature.timetable.domain.CourseRules.WeekParity
import com.star.schedule.feature.timetable.presentation.components.CourseDragSelectGrid
import com.star.schedule.feature.timetable.presentation.components.CourseDragSelectGridItem
import com.star.schedule.feature.timetable.presentation.components.CourseWeekdayBar

/**
 * 点击极光定影课表中的任意时间格后，从底部弹出的 `ModalBottomSheet`：
 * - 默认列表态：**一个课程一张独立卡片**，完整呈现课程名、星期节次与上下课时间、周次、地点、任课教师及同课其他时段；
 * - 每张卡片均支持 **「手动修改」**（直接在底部浮层内修改字段/星期/节次/周次并即刻刷新预览）与 **「让 AI 修改」**（带入底部输入框交由 AI 调整）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PreviewCourseBottomSheet(
    slotDayOfWeek: Int,
    slotPeriodsLabel: String,
    courses: List<IndexedPreviewCourse>,
    plan: ImportedTimetablePlan,
    dayShortLabels: List<String>,
    onDismiss: () -> Unit,
    onSaveManualEdit: (courseIndex: Int, updatedCourse: ImportedCourse) -> Unit,
    onDeleteCourse: (courseIndex: Int) -> Unit,
    onAskAiToEdit: (course: ImportedCourse) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (courses.isEmpty()) return

    val sheetState = rememberBottomSheetState(
        SheetValue.Hidden,
        setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var editingCourseIndex by rememberSaveable { mutableStateOf<Int?>(null) }

    val activeEditingTarget = editingCourseIndex?.let { targetIdx ->
        plan.courses.getOrNull(targetIdx)?.let { targetIdx to it }
    }
    if (editingCourseIndex != null && activeEditingTarget == null) {
        editingCourseIndex = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag(PREVIEW_COURSE_SHEET_TAG),
    ) {
        AnimatedContent(
            targetState = activeEditingTarget?.first,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "preview_course_sheet_mode",
        ) { currentEditingIndex ->
            if (currentEditingIndex == null) {
                PreviewCourseCardsListContent(
                    slotDayOfWeek = slotDayOfWeek,
                    slotPeriodsLabel = slotPeriodsLabel,
                    courses = courses,
                    plan = plan,
                    dayShortLabels = dayShortLabels,
                    onStartManualEdit = { indexInPlan -> editingCourseIndex = indexInPlan },
                    onAskAiToEdit = onAskAiToEdit,
                )
            } else {
                val targetCourse = plan.courses.getOrNull(currentEditingIndex)
                if (targetCourse != null) {
                    PreviewCourseManualEditorContent(
                        courseIndex = currentEditingIndex,
                        initialCourse = targetCourse,
                        lessonTimes = plan.lessonTimes,
                        canDelete = plan.courses.size > 1,
                        onBack = { editingCourseIndex = null },
                        onSave = { updated ->
                            onSaveManualEdit(currentEditingIndex, updated)
                            if (courses.size <= 1) {
                                onDismiss()
                            } else {
                                editingCourseIndex = null
                            }
                        },
                        onDelete = {
                            editingCourseIndex = null
                            onDeleteCourse(currentEditingIndex)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewCourseCardsListContent(
    slotDayOfWeek: Int,
    slotPeriodsLabel: String,
    courses: List<IndexedPreviewCourse>,
    plan: ImportedTimetablePlan,
    dayShortLabels: List<String>,
    onStartManualEdit: (Int) -> Unit,
    onAskAiToEdit: (ImportedCourse) -> Unit,
) {
    val slotDayLabel = dayShortLabels.getOrElse(slotDayOfWeek - 1) { slotDayOfWeek.toString() }
    val lessonTimeMap = remember(plan.lessonTimes) {
        plan.lessonTimes.associateBy { it.period }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.ai_recognize_preview_sheet_title,
                    slotDayLabel,
                    slotPeriodsLabel,
                ),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (courses.size > 1) {
                Text(
                    text = stringResource(R.string.ai_recognize_preview_sheet_course_count, courses.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        courses.forEach { item ->
            PreviewSingleCourseCard(
                item = item,
                plan = plan,
                lessonTimeMap = lessonTimeMap,
                dayShortLabels = dayShortLabels,
                onManualEdit = { onStartManualEdit(item.indexInPlan) },
                onAiEdit = { onAskAiToEdit(item.course) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PreviewSingleCourseCard(
    item: IndexedPreviewCourse,
    plan: ImportedTimetablePlan,
    lessonTimeMap: Map<Int, ImportedLessonTime>,
    dayShortLabels: List<String>,
    onManualEdit: () -> Unit,
    onAiEdit: () -> Unit,
) {
    val course = item.course
    val dayShort = dayShortLabels.getOrElse(course.dayOfWeek - 1) { course.dayOfWeek.toString() }
    val sortedPeriods = remember(course.periods) { course.periods.distinct().sorted() }
    val periodsCompact = remember(sortedPeriods) { formatWeeksCompact(sortedPeriods) }

    val clockRange = remember(sortedPeriods, lessonTimeMap) {
        if (sortedPeriods.isEmpty()) {
            null
        } else {
            val isContiguous = sortedPeriods.zipWithNext().all { (a, b) -> b == a + 1 }
            if (!isContiguous) {
                null
            } else {
                val start = lessonTimeMap[sortedPeriods.first()]?.startTime?.takeIf { it.isNotBlank() }
                val end = lessonTimeMap[sortedPeriods.last()]?.endTime?.takeIf { it.isNotBlank() }
                if (start != null && end != null) start to end else null
            }
        }
    }

    val timeText = if (clockRange != null) {
        stringResource(
            R.string.ai_recognize_preview_card_time_with_clock,
            dayShort,
            periodsCompact,
            clockRange.first,
            clockRange.second,
        )
    } else {
        stringResource(
            R.string.ai_recognize_preview_card_time_no_clock,
            dayShort,
            periodsCompact,
        )
    }

    val weeksSummary = remember(course.weeks) { CourseRules.formatWeeksSummary(course.weeks) }
    val weeksText = when (weeksSummary?.parity) {
        WeekParity.ODD -> stringResource(R.string.course_weeks_odd, weeksSummary.rangeText)
        WeekParity.EVEN -> stringResource(R.string.course_weeks_even, weeksSummary.rangeText)
        WeekParity.ALL -> stringResource(R.string.course_weeks_range, weeksSummary.rangeText)
        null -> stringResource(R.string.course_detail_weeks_none)
    }

    val otherSessionsSummary = remember(plan.courses, item.indexInPlan, course.name, dayShortLabels) {
        val others = plan.courses.mapIndexedNotNull { idx, other ->
            if (idx == item.indexInPlan || other.name.trim() != course.name.trim()) {
                null
            } else {
                val d = dayShortLabels.getOrElse(other.dayOfWeek - 1) { other.dayOfWeek.toString() }
                val p = formatWeeksCompact(other.periods)
                "周$d 第${p}节"
            }
        }
        others.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    val badgeContainerColor = if (item.tone == PreviewCellTone.Tertiary) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val badgeContentColor = if (item.tone == PreviewCellTone.Tertiary) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("$PREVIEW_COURSE_CARD_TAG_PREFIX${item.indexInPlan}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = course.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = badgeContainerColor,
                    contentColor = badgeContentColor,
                ) {
                    Text(
                        text = stringResource(
                            R.string.ai_recognize_preview_card_time_no_clock,
                            dayShort,
                            periodsCompact,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CourseCardInfoRow(
                    icon = Icons.Rounded.Schedule,
                    text = timeText,
                )
                CourseCardInfoRow(
                    icon = Icons.Rounded.DateRange,
                    text = weeksText,
                )
                CourseCardInfoRow(
                    icon = Icons.Rounded.LocationOn,
                    text = course.location.trim().ifEmpty {
                        stringResource(R.string.ai_recognize_preview_card_location_empty)
                    },
                    muted = course.location.isBlank(),
                )
                CourseCardInfoRow(
                    icon = Icons.Rounded.Person,
                    text = course.teacher.trim().ifEmpty {
                        stringResource(R.string.ai_recognize_preview_card_teacher_empty)
                    },
                    muted = course.teacher.isBlank(),
                )
                if (otherSessionsSummary != null) {
                    CourseCardInfoRow(
                        icon = Icons.Rounded.EventRepeat,
                        text = stringResource(
                            R.string.ai_recognize_preview_card_other_sessions,
                            otherSessionsSummary,
                        ),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onAiEdit,
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("$PREVIEW_CARD_AI_EDIT_TAG_PREFIX${item.indexInPlan}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.ai_recognize_preview_card_ai_edit),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Button(
                    onClick = onManualEdit,
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("$PREVIEW_CARD_MANUAL_EDIT_TAG_PREFIX${item.indexInPlan}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.ai_recognize_preview_card_manual_edit),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CourseCardInfoRow(
    icon: ImageVector,
    text: String,
    muted: Boolean = false,
) {
    val contentColor = if (muted) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PreviewCourseManualEditorContent(
    courseIndex: Int,
    initialCourse: ImportedCourse,
    lessonTimes: List<ImportedLessonTime>,
    canDelete: Boolean,
    onBack: () -> Unit,
    onSave: (ImportedCourse) -> Unit,
    onDelete: () -> Unit,
) {
    var name by rememberSaveable(courseIndex) { mutableStateOf(initialCourse.name) }
    var location by rememberSaveable(courseIndex) { mutableStateOf(initialCourse.location) }
    var teacher by rememberSaveable(courseIndex) { mutableStateOf(initialCourse.teacher) }
    var dayOfWeek by rememberSaveable(courseIndex) { mutableIntStateOf(initialCourse.dayOfWeek.coerceIn(1, 7)) }
    var selectedPeriods by rememberSaveable(
        courseIndex,
        stateSaver = IntSetSaver,
    ) {
        mutableStateOf(initialCourse.periods.toSet())
    }
    var selectedWeeks by rememberSaveable(
        courseIndex,
        stateSaver = IntSetSaver,
    ) {
        mutableStateOf(initialCourse.weeks.toSet())
    }
    var showExtendedWeeks by rememberSaveable(courseIndex) {
        mutableStateOf((initialCourse.weeks.maxOrNull() ?: 0) > CourseRules.DEFAULT_VISIBLE_WEEKS)
    }

    val trimmedName = name.trim()
    val nameEmptyError = trimmedName.isEmpty()
    val nameTooLongError = trimmedName.length > CourseRules.COURSE_NAME_MAX_LENGTH
    val locationTooLongError = location.trim().length > CourseRules.COURSE_LOCATION_MAX_LENGTH
    val teacherTooLongError = teacher.trim().length > CourseRules.COURSE_TEACHER_MAX_LENGTH
    val periodsEmptyError = selectedPeriods.isEmpty()
    val weeksEmptyError = selectedWeeks.isEmpty()

    val isValid = !nameEmptyError &&
        !nameTooLongError &&
        !locationTooLongError &&
        !teacherTooLongError &&
        !periodsEmptyError &&
        !weeksEmptyError

    val maxPeriod = remember(lessonTimes, initialCourse.periods) {
        maxOf(
            lessonTimes.maxOfOrNull { it.period } ?: 0,
            initialCourse.periods.maxOrNull() ?: 0,
            8,
        ).coerceAtMost(20)
    }
    val timeMap = remember(lessonTimes) { lessonTimes.associateBy { it.period } }
    val periodGridItems = (1..maxPeriod).map { period ->
        CourseDragSelectGridItem(
            value = period,
            label = stringResource(R.string.course_period_cell_label, period),
            supporting = timeMap[period]?.startTime?.takeIf { it.isNotBlank() },
        )
    }

    val visibleMaxWeek = if (showExtendedWeeks) {
        CourseRules.MAX_WEEK
    } else {
        CourseRules.DEFAULT_VISIBLE_WEEKS
    }
    val weekGridItems = remember(visibleMaxWeek) {
        (CourseRules.MIN_WEEK..visibleMaxWeek).map { w ->
            CourseDragSelectGridItem(value = w, label = w.toString())
        }
    }

    val triggerSave: () -> Unit = {
        if (isValid) {
            onSave(
                ImportedCourse(
                    name = trimmedName,
                    location = location.trim(),
                    dayOfWeek = dayOfWeek,
                    periods = selectedPeriods.sorted(),
                    weeks = selectedWeeks.sorted(),
                    teacher = teacher.trim(),
                ),
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                )
            }
            Text(
                text = stringResource(R.string.ai_recognize_preview_edit_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = triggerSave,
                enabled = isValid,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.testTag(PREVIEW_MANUAL_SAVE_BUTTON_TAG),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.label_course_name)) },
                    placeholder = { Text(stringResource(R.string.course_name_placeholder)) },
                    singleLine = true,
                    isError = nameEmptyError || nameTooLongError,
                    supportingText = when {
                        nameEmptyError -> ({ Text(stringResource(R.string.error_course_name_required)) })
                        nameTooLongError -> ({ Text(stringResource(R.string.error_course_name_too_long)) })
                        else -> null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PREVIEW_MANUAL_NAME_INPUT_TAG),
                )

                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text(stringResource(R.string.label_location_input)) },
                    placeholder = { Text(stringResource(R.string.course_location_placeholder)) },
                    singleLine = true,
                    isError = locationTooLongError,
                    supportingText = if (locationTooLongError) {
                        { Text(stringResource(R.string.error_location_too_long)) }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PREVIEW_MANUAL_LOCATION_INPUT_TAG),
                )

                OutlinedTextField(
                    value = teacher,
                    onValueChange = { teacher = it },
                    label = { Text(stringResource(R.string.course_teacher_label)) },
                    placeholder = { Text(stringResource(R.string.course_teacher_placeholder)) },
                    singleLine = true,
                    isError = teacherTooLongError,
                    supportingText = if (teacherTooLongError) {
                        { Text(stringResource(R.string.error_teacher_too_long)) }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PREVIEW_MANUAL_TEACHER_INPUT_TAG),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SheetSectionTitle(stringResource(R.string.course_section_weekday))
            CourseWeekdayBar(
                selectedDayOfWeek = dayOfWeek,
                onSelectDay = { dayOfWeek = it },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetSectionTitle(stringResource(R.string.course_section_periods))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CourseDragSelectGrid(
                        items = periodGridItems,
                        selected = selectedPeriods,
                        columns = 4,
                        onSelectionChange = { selectedPeriods = it },
                    )
                    Text(
                        text = if (periodsEmptyError) {
                            stringResource(R.string.error_periods_empty)
                        } else {
                            stringResource(R.string.course_drag_select_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (periodsEmptyError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetSectionTitle(stringResource(R.string.course_section_weeks))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    SheetWeekQuickBar(
                        selectedWeeks = selectedWeeks,
                        visibleMaxWeek = visibleMaxWeek,
                        onSelectWeeks = { selectedWeeks = it },
                    )
                    Spacer(Modifier.height(8.dp))
                    CourseDragSelectGrid(
                        items = weekGridItems,
                        selected = selectedWeeks,
                        columns = 5,
                        onSelectionChange = { selectedWeeks = it },
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (weeksEmptyError) {
                                stringResource(R.string.error_weeks_empty)
                            } else {
                                stringResource(R.string.course_drag_select_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (weeksEmptyError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClick = { showExtendedWeeks = !showExtendedWeeks },
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    if (showExtendedWeeks) {
                                        R.string.course_weeks_collapse
                                    } else {
                                        R.string.course_weeks_expand
                                    },
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                imageVector = if (showExtendedWeeks) {
                                    Icons.Rounded.ExpandLess
                                } else {
                                    Icons.Rounded.ExpandMore
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (canDelete) {
                FilledTonalButton(
                    onClick = onDelete,
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_delete))
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = onBack,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(
                onClick = triggerSave,
                enabled = isValid,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun SheetSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 6.dp),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SheetWeekQuickBar(
    selectedWeeks: Set<Int>,
    visibleMaxWeek: Int,
    onSelectWeeks: (Set<Int>) -> Unit,
) {
    val allSet = remember(visibleMaxWeek) { (CourseRules.MIN_WEEK..visibleMaxWeek).toSet() }
    val oddSet = remember(visibleMaxWeek) {
        (CourseRules.MIN_WEEK..visibleMaxWeek).filter { it % 2 != 0 }.toSet()
    }
    val evenSet = remember(visibleMaxWeek) {
        (CourseRules.MIN_WEEK..visibleMaxWeek).filter { it % 2 == 0 }.toSet()
    }

    val options = listOf(
        Triple(stringResource(R.string.course_weeks_quick_all), selectedWeeks == allSet) { onSelectWeeks(allSet) },
        Triple(stringResource(R.string.course_weeks_quick_odd), selectedWeeks == oddSet) { onSelectWeeks(oddSet) },
        Triple(stringResource(R.string.course_weeks_quick_even), selectedWeeks == evenSet) { onSelectWeeks(evenSet) },
        Triple(stringResource(R.string.course_weeks_quick_clear), selectedWeeks.isEmpty()) { onSelectWeeks(emptySet()) },
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, (label, checked, action) ->
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(
                checked = checked,
                onCheckedChange = { action() },
                buttonSize = ToggleButtonSize.Small,
                shapes = shapes,
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceBright,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val IntSetSaver = listSaver<Set<Int>, Int>(
    save = { it.toList() },
    restore = { it.toSet() },
)

internal const val PREVIEW_COURSE_SHEET_TAG = "ai_preview_course_sheet"
internal const val PREVIEW_COURSE_CARD_TAG_PREFIX = "ai_preview_course_card_"
internal const val PREVIEW_CARD_MANUAL_EDIT_TAG_PREFIX = "ai_preview_card_manual_edit_"
internal const val PREVIEW_CARD_AI_EDIT_TAG_PREFIX = "ai_preview_card_ai_edit_"
internal const val PREVIEW_MANUAL_NAME_INPUT_TAG = "ai_preview_manual_name_input"
internal const val PREVIEW_MANUAL_LOCATION_INPUT_TAG = "ai_preview_manual_location_input"
internal const val PREVIEW_MANUAL_TEACHER_INPUT_TAG = "ai_preview_manual_teacher_input"
internal const val PREVIEW_MANUAL_SAVE_BUTTON_TAG = "ai_preview_manual_save_button"
