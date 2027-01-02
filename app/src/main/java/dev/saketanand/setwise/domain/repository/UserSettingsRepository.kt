package dev.saketanand.setwise.domain.repository

import dev.saketanand.setwise.domain.model.Sex
import dev.saketanand.setwise.domain.model.UserSettings
import dev.saketanand.setwise.domain.model.WeeklyRecap
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** The user's settings, stored on the phone. */
interface UserSettingsRepository {

    /** Emits again whenever a setting changes. */
    val settings: Flow<UserSettings>

    /**
     * Null clears it. Values outside [UserSettings.BODY_WEIGHT_RANGE_KG] are rejected (false).
     *
     * @param measuredAt null: now, as it's being typed in.
     */
    suspend fun setBodyWeightKg(kg: Double?, measuredAt: Instant? = null): Boolean

    /** Blank clears it. */
    suspend fun setName(name: String?)

    /** False (nothing saved) if the age is implausible. */
    suspend fun setAge(age: Int?, today: java.time.LocalDate): Boolean

    suspend fun setSex(sex: Sex?)

    /** Null: each exercise's own rest. */
    suspend fun setRestSecOverride(seconds: Int?)

    suspend fun setRestSound(on: Boolean)

    suspend fun setRestVibrate(on: Boolean)

    suspend fun setWorkoutNotification(on: Boolean)

    /** False (nothing saved) if the height is implausible. */
    suspend fun setHeightCm(cm: Double?): Boolean

    /** The days, or none with [noFixedDays] ("None": they change week to week); days given turn None off. */
    suspend fun setTrainingDays(days: Set<DayOfWeek>, noFixedDays: Boolean = false)

    suspend fun setAskAboutUnloggedDays(ask: Boolean)

    suspend fun setOnboardingDone()

    suspend fun setCheckInLastAskedOn(day: LocalDate)

    /** The week (Monday) whose summary was closed; null shows it again. */
    suspend fun setWeeklySummaryDismissed(weekStart: LocalDate?)

    suspend fun setWeeklyRecap(recap: WeeklyRecap)

    /**
     * Replaces what the user set with [settings] (from a backup), all at once. Implausible values are
     * left out. Onboarding counts as done; the week's recap is forgotten (it was about the old workouts).
     */
    suspend fun restore(settings: UserSettings)
}
