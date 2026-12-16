package dev.hypervivopods.panel.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.pods.CalibrationCapability
import dev.hypervivopods.panel.pods.CalibrationCommand
import dev.hypervivopods.panel.pods.CalibrationState
import dev.hypervivopods.panel.pods.HearingProfile
import dev.hypervivopods.panel.pods.HearingProfileStore
import dev.hypervivopods.panel.utils.miuiStrongToast.data.HyperVivoPodsAction
import dev.hypervivopods.panel.ui.components.AppearanceDetailScaffold
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text

internal fun sendCalibrationCommand(context: Context, address: String, command: String, extras: Intent.() -> Unit = {}) {
    context.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_CALIBRATION_COMMAND).apply {
        setPackage("com.android.bluetooth")
        putExtra("address", address)
        putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_COMMAND, command)
        extras()
    })
}

@Composable
internal fun EarphoneSubpageScaffold(
    title: Int,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    AppearanceDetailScaffold(
        title = stringResource(title),
        onBack = onBack,
        scrollBehavior = MiuixScrollBehavior(),
        content = content,
    )
}

@Composable
internal fun CalibrationUnavailable(padding: PaddingValues) {
    Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.calibration_connection_required))
    }
}

@Composable
internal fun HearingDevicePage(
    address: String,
    state: CalibrationState,
    capability: CalibrationCapability,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    var profiles by remember(address) { mutableStateOf(HearingProfileStore.load(context, address)) }

    fun send(command: String, extras: Intent.() -> Unit = {}) {
        sendCalibrationCommand(context, address, command, extras)
    }
    LaunchedEffect(address) { send(CalibrationCommand.REFRESH) }
    DisposableEffect(address) {
        onDispose { send(CalibrationCommand.CANCEL) }
    }
    LaunchedEffect(address, state.savedProfile) {
        val profile = state.savedProfile ?: return@LaunchedEffect
        val previous = profiles.firstOrNull { it.uid == profile.uid }
        // A readback has no scan data and must never replace a full local profile.
        if (previous == null || profile.scan.isNotEmpty()) {
            profiles = HearingProfileStore.upsert(context, address, profile)
        }
    }

    HearingPage(
        contentPadding = contentPadding,
        state = state,
        supported = capability.hearingEnhancement,
        onStart = { send(CalibrationCommand.START_HEARING) },
        onAnswer = { heard ->
            send(CalibrationCommand.ANSWER) { putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_HEARD, heard) }
        },
        onLevel = { level, released ->
            send(CalibrationCommand.SET_LEVEL) {
                putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_LEVEL, level)
                putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_RELEASED, released)
            }
        },
        onNext = { send(CalibrationCommand.NEXT) },
        onPrevious = { send(CalibrationCommand.PREVIOUS) },
        onSave = { name ->
            send(CalibrationCommand.SAVE) { putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_NAME, name) }
        },
        onCancel = { send(CalibrationCommand.CANCEL) },
        onEnabledChange = { enabled ->
            send(CalibrationCommand.SET_ENABLED) { putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_ENABLED, enabled) }
        },
        onPreview = { preview, profile ->
            send(CalibrationCommand.PREVIEW) {
                putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_PREVIEW, preview)
                if (profile != null) putExtra(
                    HyperVivoPodsAction.EXTRA_CALIBRATION_PROFILE,
                    Json.encodeToString(HearingProfile.serializer(), profile),
                )
            }
        },
        profiles = profiles,
        requiresEarScan = capability.earScan,
        onSelectProfile = { profile ->
            if (profile == null) {
                send(CalibrationCommand.SET_ENABLED) { putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_ENABLED, false) }
            } else {
                send(CalibrationCommand.APPLY_PROFILE) {
                    putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_PROFILE, Json.encodeToString(HearingProfile.serializer(), profile))
                }
            }
        },
        onDeleteProfile = { profile -> profiles = HearingProfileStore.remove(context, address, profile.uid) },
        onRenameProfile = { profile, name ->
            profiles = HearingProfileStore.upsert(context, address, profile.copy(name = name))
        },
    )
}
