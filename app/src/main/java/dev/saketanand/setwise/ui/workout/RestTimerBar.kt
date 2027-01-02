package dev.saketanand.setwise.ui.workout

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.saketanand.setwise.R
import dev.saketanand.setwise.ui.LocalBootClock
import dev.saketanand.setwise.ui.designsystem.components.SetwiseButton
import dev.saketanand.setwise.ui.designsystem.components.SetwiseButtonDefaults
import dev.saketanand.setwise.ui.designsystem.components.SetwiseButtonSize
import dev.saketanand.setwise.ui.designsystem.components.SetwiseButtonStyle
import dev.saketanand.setwise.ui.designsystem.preview.PreviewComponents
import dev.saketanand.setwise.ui.designsystem.preview.SetwisePreview
import dev.saketanand.setwise.util.toClockLabel
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/**
 * Bottom bar while resting (design): progress line, −15, "REST · NEXT SET 3" over the countdown,
 * +15, Skip. Counts down by itself from [RestUi.endsAtElapsed]; the ViewModel only changes it
 * on ±15 / Skip / a new rest.
 */
@Composable
fun RestTimerBar(
    rest: RestUi,
    onAction: (ActiveWorkoutAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Ticks 10× a second: read only where it's drawn, so the bar itself doesn't recompose (#77).
    val remaining = rememberRemainingMillis(rest.endsAtElapsed)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 20.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape),
    ) {
        RestProgress(fraction = { if (rest.totalMillis > 0) remaining.longValue.toFloat() / rest.totalMillis else 0f })
        // Above the buttons, with the bar's whole width: exercise names can be long (#218).
        Text(
            text = restLabel(rest).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp),
        )
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val minus = stringResource(R.string.a11y_rest_minus_15)
            SetwiseButton(
                text = stringResource(R.string.rest_minus_15),
                onClick = { onAction(ActiveWorkoutAction.OnRestAdjust(-15)) },
                style = SetwiseButtonStyle.Outlined,
                size = SetwiseButtonSize.Medium,
                modifier = Modifier
                    .widthIn(min = 56.dp)
                    .semantics { contentDescription = minus },
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                RestCountdown(remainingMillis = { remaining.longValue })
            }
            val plus = stringResource(R.string.a11y_rest_plus_15)
            SetwiseButton(
                text = stringResource(R.string.rest_plus_15),
                onClick = { onAction(ActiveWorkoutAction.OnRestAdjust(15)) },
                style = SetwiseButtonStyle.Outlined,
                size = SetwiseButtonSize.Medium,
                modifier = Modifier
                    .widthIn(min = 56.dp)
                    .semantics { contentDescription = plus },
            )
            SetwiseButton(
                text = stringResource(R.string.skip),
                onClick = { onAction(ActiveWorkoutAction.OnRestSkip) },
                style = SetwiseButtonStyle.Tonal,
                size = SetwiseButtonSize.Medium,
                colors = SetwiseButtonDefaults.colors(SetwiseButtonStyle.Tonal)
                    .copy(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
    }
}

/** "Rest · next set 3", "Rest · next: Overhead Press" or "Rest". */
@Composable
@ReadOnlyComposable
private fun restLabel(rest: RestUi): String = when {
    rest.nextSetNumber != null -> stringResource(R.string.rest_next_set, rest.nextSetNumber)
    rest.nextExerciseName != null -> stringResource(R.string.rest_next_exercise, rest.nextExerciseName)
    else -> stringResource(R.string.rest)
}

/** "0:56": recomposes once a second, when the shown second changes, not on every tick. */
@Composable
private fun RestCountdown(remainingMillis: () -> Long) {
    // Round up: shows 0:01 until it's really over, never 0:00 while still resting.
    val seconds by remember(remainingMillis) { derivedStateOf { (remainingMillis() + 999) / 1_000 } }
    Text(
        text = (seconds * 1_000).milliseconds.toClockLabel(),
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.primary,
        // Screen readers announce the time when it changes a lot (polite = not every tick).
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** 4dp line, Volt part = time left: drawn from [fraction] at draw time, so ticks don't recompose. */
@Composable
private fun RestProgress(fraction: () -> Float) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .drawBehind {
                drawRect(track)
                drawRect(fill, size = Size(size.width * fraction().coerceIn(0f, 1f), size.height))
            },
    )
}

/** Milliseconds until [endsAtElapsed], updated 10× a second so the progress line moves smoothly. */
@Composable
private fun rememberRemainingMillis(endsAtElapsed: Long): LongState {
    val clock = LocalBootClock.current
    val remaining = remember(endsAtElapsed) { mutableLongStateOf((endsAtElapsed - clock()).coerceAtLeast(0)) }
    LaunchedEffect(endsAtElapsed, clock) {
        while (true) {
            remaining.longValue = (endsAtElapsed - clock()).coerceAtLeast(0)
            delay(100)
        }
    }
    return remaining
}

@PreviewComponents
@Composable
private fun RestTimerBarPreview() = SetwisePreview(padding = 0.dp) {
    RestTimerBar(
        rest = RestUi(
            endsAtElapsed = SystemClock.elapsedRealtime() + 56_000,
            totalMillis = 90_000,
            nextSetNumber = 3,
            nextExerciseName = null,
        ),
        onAction = {},
    )
}
