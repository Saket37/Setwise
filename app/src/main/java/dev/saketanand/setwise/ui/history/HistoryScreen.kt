package dev.saketanand.setwise.ui.history

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.saketanand.setwise.R
import dev.saketanand.setwise.domain.model.DayState
import dev.saketanand.setwise.domain.model.DayStatus
import dev.saketanand.setwise.ui.ObserveAsEvents
import dev.saketanand.setwise.ui.currentLocale
import dev.saketanand.setwise.ui.designsystem.components.IconTile
import dev.saketanand.setwise.ui.designsystem.components.SectionLabel
import dev.saketanand.setwise.ui.designsystem.components.SetwiseDayChoices
import dev.saketanand.setwise.ui.designsystem.components.SetwiseEmptyState
import dev.saketanand.setwise.ui.designsystem.components.SetwiseIconButton
import dev.saketanand.setwise.ui.designsystem.components.SetwiseIconButtonDefaults
import dev.saketanand.setwise.ui.designsystem.components.SetwiseInputBar
import dev.saketanand.setwise.ui.designsystem.components.SetwiseListCard
import dev.saketanand.setwise.ui.designsystem.components.SetwiseListCardDefaults
import dev.saketanand.setwise.ui.designsystem.components.SetwiseListCardOutline
import dev.saketanand.setwise.ui.designsystem.components.SetwiseTag
import dev.saketanand.setwise.ui.designsystem.components.SetwiseTagDefaults
import dev.saketanand.setwise.ui.designsystem.theme.numberLarge
import dev.saketanand.setwise.ui.designsystem.theme.numberMedium
import dev.saketanand.setwise.ui.navigation.Route
import dev.saketanand.setwise.util.toShortDayLabel
import dev.saketanand.setwise.util.toShortDurationLabel
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.collections.immutable.ImmutableList
import org.koin.androidx.compose.koinViewModel

/**
 * Destination: [Route.History].
 * @param onOpenWorkout Opens the workout summary.
 * @param onWorkoutStarted Opens a workout just started for a past day ("Log workout").
 */
@Composable
fun HistoryScreenRoot(
    onOpenWorkout: (workoutId: Long) -> Unit,
    onWorkoutStarted: (workoutId: Long) -> Unit,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is HistoryEvent.WorkoutStarted -> onWorkoutStarted(event.workoutId)
            // TODO: replace with a snackbar once the screen has a SnackbarHost.
            HistoryEvent.WorkoutAlreadyRunning ->
                Toast.makeText(context, R.string.workout_already_running, Toast.LENGTH_LONG).show()
            HistoryEvent.SaveFailed -> Toast.makeText(context, R.string.save_failed, Toast.LENGTH_SHORT).show()
        }
    }
    HistoryScreen(
        uiState = uiState,
        onAction = { action ->
            when (action) {
                is HistoryAction.OnWorkoutClick -> onOpenWorkout(action.workoutId)
                else -> viewModel.onAction(action)
            }
        },
    )
}

/** Design "History": title, this week's strip, then finished workouts by month. */
@Composable
fun HistoryScreen(
    uiState: HistoryUiState,
    onAction: (HistoryAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCalendar by rememberSaveable { mutableStateOf(false) }
    val askField = rememberTextFieldState()
    var isAskFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val ask = uiState.ask
    // The ask panel (or, while typing a question, what can be asked) instead of the history.
    val showAsk = ask.isOpen || (isAskFocused && askField.text.isEmpty())
    val send = {
        onAction(HistoryAction.OnAsk(askField.text.toString()))
        focusManager.clearFocus()
    }
    if (showCalendar) {
        HistoryCalendarSheet(
            uiState = uiState,
            onDayClick = { onAction(HistoryAction.OnCalendarDayClick(it)) },
            onDismiss = { showCalendar = false },
        )
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier.padding(top = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.history),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                if (uiState.days.isNotEmpty()) {
                    SetwiseIconButton(
                        icon = R.drawable.ic_calendar,
                        contentDescription = stringResource(R.string.show_calendar),
                        onClick = { showCalendar = true },
                        size = 44.dp,
                        iconSize = 22.dp,
                        colors = SetwiseIconButtonDefaults.plainColors(),
                    )
                }
            }
            if (!uiState.isEmpty || ask.isOpen) {
                SetwiseInputBar(
                    state = askField,
                    placeholder = stringResource(R.string.ask_placeholder),
                    onSubmit = send,
                    leadingIcon = R.drawable.ic_ai_sparkle,
                    onFocusChange = { isAskFocused = it },
                    modifier = Modifier.padding(horizontal = 20.dp),
                ) {
                    if (ask.isOpen) {
                        SetwiseIconButton(
                            icon = R.drawable.ic_close,
                            contentDescription = stringResource(R.string.ask_close),
                            onClick = {
                                askField.clearText()
                                focusManager.clearFocus()
                                onAction(HistoryAction.OnAskClosed)
                            },
                            size = 44.dp,
                            iconSize = 20.dp,
                            colors = SetwiseIconButtonDefaults.plainColors(MaterialTheme.colorScheme.onSurfaceVariant),
                        )
                    }
                    SetwiseIconButton(
                        icon = R.drawable.ic_send,
                        contentDescription = stringResource(R.string.ask_send),
                        onClick = send,
                        enabled = askField.text.isNotBlank(),
                        size = 44.dp,
                        iconSize = 20.dp,
                    )
                }
            }
            if (uiState.days.isNotEmpty() && !showAsk) {
                DayStrip(
                    days = uiState.days,
                    selectedDate = uiState.selectedDate,
                    onDayClick = { onAction(HistoryAction.OnDayClick(it)) },
                )
            }
            val selected = uiState.selectedDate
            if (selected != null && uiState.isSelectedDayEmpty && !showAsk) {
                EmptyDayCard(
                    date = selected,
                    state = uiState.selectedDayState,
                    canCheckIn = uiState.canCheckInSelectedDay,
                    unloggedRun = uiState.unloggedRun,
                    onAction = onAction,
                )
            }
        }
        when {
            ask.isOpen -> AskPanel(ask = ask, onAction = { action ->
                // A suggested question goes in the bar too.
                if (action is HistoryAction.OnAsk) askField.setTextAndPlaceCursorAtEnd(action.question)
                onAction(action)
            })
            showAsk -> Suggestions(
                onAsk = { question ->
                    askField.setTextAndPlaceCursorAtEnd(question)
                    focusManager.clearFocus()
                    onAction(HistoryAction.OnAsk(question))
                },
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            uiState.isLoading -> Unit
            uiState.isEmpty -> SetwiseEmptyState(
                title = stringResource(R.string.no_workouts_yet),
                message = stringResource(R.string.no_workouts_yet_message),
                icon = R.drawable.ic_nav_history,
            )
            else -> WorkoutList(uiState = uiState, onAction = onAction)
        }
    }
}

/** Finished workouts by month. Jumps to the selected day and outlines its workouts. */
@Composable
private fun WorkoutList(uiState: HistoryUiState, onAction: (HistoryAction) -> Unit) {
    val listState = rememberLazyListState()
    // The pinned month header's height plus the gap below it: a jump lands just under it.
    var headerSpace by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { ListGap.roundToPx() }
    // A day tapped in the strip → its workouts (or the nearest earlier ones) at the top.
    LaunchedEffect(uiState.selectedDate) {
        val date = uiState.selectedDate ?: return@LaunchedEffect
        val index = listIndexOf(date, uiState.months) ?: return@LaunchedEffect // empty day: card instead
        listState.animateScrollToItem(index, scrollOffset = -headerSpace)
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(ListGap),
    ) {
        uiState.months.forEach { month ->
            // Pinned while its workouts scroll under it (#195); the next month pushes it off.
            stickyHeader(key = "month-${month.month}", contentType = "month") {
                val label = month.month.format(DateTimeFormatter.ofPattern("LLLL yyyy", currentLocale()))
                SectionLabel(
                    text = label,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(top = 8.dp, bottom = 2.dp)
                        .onSizeChanged { size -> headerSpace = size.height + gap }
                        .semantics { heading() },
                )
            }
            items(month.workouts, key = { "workout-${it.id}" }, contentType = { "workout" }) { workout ->
                HistoryWorkoutRow(
                    workout = workout,
                    isHighlighted = workout.date == uiState.selectedDate,
                    onClick = { onAction(HistoryAction.OnWorkoutClick(workout.id)) },
                )
            }
        }
    }
}

/**
 * Day chips from today (right edge) back to the first workout; scroll left for the past.
 * Today is tinted, the selected day outlined, trained days dotted. Above it, the month of the
 * days in view ("October 2026", "September – October 2026"); the 1st of a month also shows the
 * month ("OCT") instead of the weekday, where it changes.
 */
@Composable
private fun DayStrip(days: ImmutableList<DayUi>, selectedDate: LocalDate?, onDayClick: (LocalDate) -> Unit) {
    val stripState = rememberLazyListState()
    // A day picked in the calendar may be scrolled out of the strip: bring it into view.
    LaunchedEffect(selectedDate) {
        val index = days.indexOfFirst { it.date == selectedDate }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val visible = stripState.layoutInfo.visibleItemsInfo.map { it.index }
        if (index !in visible.drop(1).dropLast(1)) stripState.animateScrollToItem((index - 3).coerceAtLeast(0))
    }
    // Chips at least half in view; before the first layout, today's month.
    val months by remember(days) {
        derivedStateOf {
            val info = stripState.layoutInfo
            val inView = info.visibleItemsInfo
                .filter { it.offset + it.size / 2 in info.viewportStartOffset..info.viewportEndOffset }
                .mapNotNull { days.getOrNull(it.index)?.date }
            visibleMonths(inView.ifEmpty { listOfNotNull(days.firstOrNull()?.date) })
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        months?.let { StripMonthLabel(it, Modifier.padding(horizontal = 20.dp)) }
        LazyRow(
            state = stripState,
            // Newest first + reverse layout: opens at today, on the right.
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(days, key = { it.date.toEpochDay() }, contentType = { "day" }) { day ->
                DayChip(day = day, onClick = { onDayClick(day.date) })
            }
        }
    }
}

/** "October 2026", "September – October 2026", or "December 2025 – January 2026". */
@Composable
private fun StripMonthLabel(months: ClosedRange<YearMonth>, modifier: Modifier = Modifier) {
    val locale = currentLocale()
    val monthYear = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
    val text = when {
        months.start == months.endInclusive -> months.start.format(monthYear)
        months.start.year == months.endInclusive.year ->
            stringResource(R.string.month_range, months.start.format(DateTimeFormatter.ofPattern("LLLL", locale)), months.endInclusive.format(monthYear))
        else -> stringResource(R.string.month_range, months.start.format(monthYear), months.endInclusive.format(monthYear))
    }
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun DayChip(day: DayUi, onClick: () -> Unit) {
    val locale = currentLocale()
    val description = dayDescription(day.date, day.state)
    val shape = MaterialTheme.shapes.large
    val textColor = if (day.isToday) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Column(
        modifier = Modifier
            .width(DayChipWidth)
            .height(64.dp)
            .clip(shape)
            .background(if (day.isToday) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .border(2.dp, if (day.isSelected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .selectable(selected = day.isSelected, onClick = onClick, role = Role.Tab)
            // One clear announcement per chip instead of "S", "3".
            .clearAndSetSemantics {
                contentDescription = description
                selected = day.isSelected
                this.onClick { onClick(); true }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = if (day.date.dayOfMonth == 1) {
                day.date.month.getDisplayName(TextStyle.SHORT, locale).uppercase(locale)
            } else {
                day.date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale)
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (day.isToday) textColor else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(day.date.dayOfMonth.toString(), style = MaterialTheme.typography.numberMedium, color = textColor)
        DayMark(day.state)
    }
}

/** "Friday, October 2, 2026, missed": one announcement per day (strip and calendar). */
@Composable
internal fun dayDescription(date: LocalDate, state: DayState): String {
    val dayName = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(currentLocale()))
    return when (state) {
        DayState.Trained -> stringResource(R.string.a11y_week_day_trained, dayName)
        DayState.Rest -> stringResource(R.string.a11y_day_rest, dayName)
        DayState.Missed -> stringResource(R.string.a11y_day_missed, dayName)
        DayState.Unanswered -> stringResource(R.string.a11y_day_not_logged, dayName)
        DayState.None -> dayName
    }
}

/**
 * Under the date: • trained, ✕ missed, moon = rest, ○ a past day nobody logged or answered
 * (#194); nothing otherwise (same height either way).
 */
@Composable
internal fun DayMark(state: DayState) {
    // Every mark in the same 10dp box, so the dates above line up whatever the mark.
    Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
        when (state) {
            DayState.Trained -> Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            DayState.Missed ->
                Icon(painterResource(R.drawable.ic_close), null, Modifier.fillMaxSize(), tint = MaterialTheme.colorScheme.error)
            DayState.Rest ->
                Icon(painterResource(R.drawable.ic_moon), null, Modifier.fillMaxSize(), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            DayState.Unanswered -> Box(
                Modifier
                    .size(6.dp)
                    .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
            )
            DayState.None -> Unit
        }
    }
}

/**
 * "Wed, 23 Sep · No workout logged  ✕": the selected day has nothing to jump to. A past day also
 * gets "+ Log workout [Rest] [Missed]" (tapping the selected one clears it), and, inside a run
 * of unanswered days, a way to mark them all.
 */
@Composable
private fun EmptyDayCard(
    date: LocalDate,
    state: DayState,
    canCheckIn: Boolean,
    unloggedRun: UnloggedRunUi?,
    onAction: (HistoryAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .clip(MaterialTheme.shapes.large)
            .background(SetwiseListCardDefaults.raisedColors().containerColor),
    ) {
        SetwiseListCard(
            headlineContent = { Text(date.toShortDayLabel(currentLocale())) },
            supportingContent = {
                Text(
                    stringResource(
                        when (state) {
                            DayState.Rest -> R.string.rest_day
                            DayState.Missed -> R.string.missed_day
                            else -> R.string.no_workout_logged
                        },
                    ),
                )
            },
            leadingContent = {
                IconTile(
                    icon = when (state) {
                        DayState.Rest -> R.drawable.ic_moon
                        DayState.Missed -> R.drawable.ic_close
                        else -> R.drawable.ic_nav_history
                    },
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingContent = {
                SetwiseIconButton(
                    icon = R.drawable.ic_close,
                    contentDescription = stringResource(R.string.clear_selected_day),
                    onClick = { onAction(HistoryAction.OnDayClick(date)) },
                    size = 40.dp,
                    colors = SetwiseIconButtonDefaults.plainColors(MaterialTheme.colorScheme.onSurfaceVariant),
                )
            },
            colors = SetwiseListCardDefaults.transparentColors(),
            contentPadding = PaddingValues(start = 14.dp, top = 10.dp, end = 6.dp, bottom = if (canCheckIn) 4.dp else 10.dp),
        )
        if (canCheckIn) {
            val isRest = state == DayState.Rest
            val isMissed = state == DayState.Missed
            SetwiseDayChoices(
                isRest = isRest,
                isMissed = isMissed,
                onLogWorkout = { onAction(HistoryAction.OnLogWorkoutClick(date)) },
                onRestClick = { onAction(HistoryAction.OnMarkDay(date, if (isRest) null else DayStatus.Rest)) },
                onMissedClick = { onAction(HistoryAction.OnMarkDay(date, if (isMissed) null else DayStatus.Missed)) },
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            )
            unloggedRun?.let { run ->
                UnloggedRunActions(
                    run = run,
                    onMark = { status -> onAction(HistoryAction.OnMarkDays(run.days, status)) },
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                )
            }
        }
    }
}

/** 7 chips fill a phone's width (like the design's week); more scroll in. */
private val DayChipWidth = 46.dp
private val ListGap = 8.dp

/** "FRI | 2  Push Day [2 PRs] · 1h 9m · 8,420 kg". */
@Composable
private fun HistoryWorkoutRow(workout: HistoryWorkoutUi, isHighlighted: Boolean, onClick: () -> Unit) {
    val locale = currentLocale()
    SetwiseListCard(
        onClick = onClick,
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = workout.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).uppercase(locale),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(workout.date.dayOfMonth.toString(), style = MaterialTheme.typography.numberLarge)
                }
                Box(
                    Modifier
                        .padding(start = 0.dp)
                        .width(1.dp)
                        .height(44.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(workout.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (workout.personalRecords > 0) {
                    SetwiseTag(
                        text = pluralStringResource(R.plurals.pr_count, workout.personalRecords, workout.personalRecords),
                        style = SetwiseTagDefaults.pr().copy(
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                            textStyle = MaterialTheme.typography.labelSmall,
                        ),
                    )
                }
            }
        },
        supportingContent = { Text(workoutMeta(workout, locale), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        outline = if (isHighlighted) SetwiseListCardOutline.Solid(MaterialTheme.colorScheme.primary) else SetwiseListCardOutline.None,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        horizontalSpacing = 14.dp,
        textSpacing = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** "1h 9m · 8,420 kg · 412 kcal": volume, else cardio distance; calories once estimated. */
@Composable
private fun workoutMeta(workout: HistoryWorkoutUi, locale: Locale): String {
    val parts = mutableListOf(workout.duration.toShortDurationLabel())
    when {
        workout.volumeKg > 0 ->
            parts += "${NumberFormat.getIntegerInstance(locale).format(workout.volumeKg.roundToLong())} ${stringResource(R.string.unit_kg)}"
        workout.distanceKm > 0 ->
            parts += "${NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(workout.distanceKm)} ${stringResource(R.string.unit_km)}"
    }
    workout.calories?.let { parts += "$it ${stringResource(R.string.unit_kcal)}" }
    return parts.joinToString(" · ")
}
