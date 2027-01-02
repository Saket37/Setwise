package dev.saketanand.setwise.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import dev.saketanand.setwise.R
import dev.saketanand.setwise.domain.health.HealthAvailability
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.ui.ObserveAsEvents
import dev.saketanand.setwise.ui.designsystem.components.SetwiseSettingsGroup
import dev.saketanand.setwise.ui.designsystem.components.SetwiseSettingsRow
import dev.saketanand.setwise.ui.designsystem.components.SetwiseSwitchRow
import kotlinx.coroutines.flow.Flow

/** "CONNECTED APPS": Health Connect, and what it's used for. Nothing until it's been checked. */
@Composable
internal fun HealthGroup(health: HealthUi, onAction: (SettingsAction) -> Unit) {
    val availability = health.availability ?: return
    val isAvailable = availability == HealthAvailability.Available
    val (value, detail) = when (availability) {
        HealthAvailability.Available ->
            (if (health.active.isEmpty()) R.string.health_connect_off else R.string.health_connect_on) to R.string.health_connect_detail
        HealthAvailability.NeedsInstall -> R.string.health_connect_install to R.string.health_connect_install_detail
        HealthAvailability.NotSupported -> R.string.health_connect_unsupported to R.string.health_connect_unsupported_detail
    }
    SetwiseSettingsGroup(title = stringResource(R.string.settings_connected_apps)) {
        SetwiseSettingsRow(
            label = stringResource(R.string.health_connect),
            value = stringResource(value),
            supporting = stringResource(detail),
            onClick = { if (availability != HealthAvailability.NotSupported) onAction(SettingsAction.OnOpenHealthConnect) },
            showDivider = isAvailable,
        )
        if (isAvailable) {
            HealthFeature.entries.forEach { feature ->
                SetwiseSwitchRow(
                    label = stringResource(feature.label()),
                    supporting = stringResource(
                        when {
                            feature in health.blocked -> R.string.health_blocked
                            feature == HealthFeature.HeartRate && feature in health.active && health.isProfileIncomplete ->
                                R.string.health_heart_rate_needs_profile
                            else -> feature.detail()
                        },
                    ),
                    checked = feature in health.active,
                    onCheckedChange = { onAction(SettingsAction.OnHealthSwitch(feature, it)) },
                    showDivider = feature != HealthFeature.entries.last(),
                )
            }
        }
    }
}

@Composable
internal fun HealthNotAllowedDialog(feature: HealthFeature, onAction: (SettingsAction) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAction(SettingsAction.OnDismissEditor) },
        title = { Text(stringResource(R.string.health_not_allowed_title)) },
        text = {
            Text(
                stringResource(
                    when (feature) {
                        HealthFeature.SaveWorkouts -> R.string.health_not_allowed_save_workouts
                        HealthFeature.HeartRate -> R.string.health_not_allowed_heart_rate
                        HealthFeature.BodyWeight -> R.string.health_not_allowed_body_weight
                    },
                ),
            )
        },
        confirmButton = { DialogButton(R.string.health_open) { onAction(SettingsAction.OnOpenHealthConnect) } },
        dismissButton = { DialogButton(R.string.cancel) { onAction(SettingsAction.OnDismissEditor) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

/** Shows Health Connect's permission screen when a switch needs it. */
@Composable
internal fun AskForHealthPermissions(events: Flow<SettingsEvent>, onAnswer: (HealthFeature) -> Unit) {
    // Kept if Android closes the app meanwhile: the answer comes to the new one.
    var asked by rememberSaveable { mutableStateOf<HealthFeature?>(null) }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        asked?.let(onAnswer)
        asked = null
    }
    ObserveAsEvents(events) { event ->
        when (event) {
            // Not while it's open (a switch tapped twice): the second request would be refused at once,
            // and the answer to the first one lost.
            is SettingsEvent.AskForHealthPermissions -> if (asked == null) {
                asked = event.feature
                ask.launch(event.permissions)
            }
        }
    }
}

/**
 * Health Connect's own screen ("App permissions" is on it: the page for one app is only for the
 * system to open); where there's none yet, its page in the Play Store.
 */
internal fun openHealthConnect(context: Context, availability: HealthAvailability?) {
    val intent = if (availability == HealthAvailability.NeedsInstall) {
        Intent(Intent.ACTION_VIEW, INSTALL_URL.toUri()).setPackage("com.android.vending")
    } else {
        Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
    }
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        cantOpen(context, intent, e)
    } catch (e: SecurityException) {
        cantOpen(context, intent, e)
    }
}

private fun cantOpen(context: Context, intent: Intent, cause: Exception) {
    Log.w("HealthSettings", "Can't open $intent", cause)
    Toast.makeText(context, R.string.health_connect_cant_open, Toast.LENGTH_SHORT).show()
}

/** Google's link for it: Health Connect's own introduction follows the install. */
private const val INSTALL_URL = "market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"

@StringRes
private fun HealthFeature.label(): Int = when (this) {
    HealthFeature.SaveWorkouts -> R.string.health_save_workouts
    HealthFeature.HeartRate -> R.string.health_heart_rate
    HealthFeature.BodyWeight -> R.string.health_body_weight
}

@StringRes
private fun HealthFeature.detail(): Int = when (this) {
    HealthFeature.SaveWorkouts -> R.string.health_save_workouts_detail
    HealthFeature.HeartRate -> R.string.health_heart_rate_detail
    HealthFeature.BodyWeight -> R.string.health_body_weight_detail
}
