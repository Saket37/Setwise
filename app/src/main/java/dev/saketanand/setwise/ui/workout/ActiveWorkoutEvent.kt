package dev.saketanand.setwise.ui.workout

import dev.saketanand.setwise.domain.model.RemovedSet

/** One-off things the ViewModel tells the screen to do. */
sealed interface ActiveWorkoutEvent {
    /** Saved as finished: open the summary. */
    data class Finished(val workoutId: Long) : ActiveWorkoutEvent

    /** Discarded (or deleted elsewhere): leave the screen. */
    data object Closed : ActiveWorkoutEvent

    data object SaveFailed : ActiveWorkoutEvent

    /** A set was deleted: offer Undo, which puts [set] back. */
    data class SetRemoved(val set: RemovedSet) : ActiveWorkoutEvent

    /** A quick-logged line was added: clear the bar, but for what's [next] in it ("treadmill 30 min"). */
    data class QuickLogAdded(val next: String?) : ActiveWorkoutEvent

    /** A spoken line, as heard: goes in the quick-log bar. */
    data class QuickLogHeard(val text: String) : ActiveWorkoutEvent
}
