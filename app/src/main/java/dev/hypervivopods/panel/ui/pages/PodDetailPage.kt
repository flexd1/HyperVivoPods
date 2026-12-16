package dev.hypervivopods.panel.ui.pages

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.artwork.ui.EarphoneHeroArtwork
import dev.hypervivopods.panel.ui.components.EarphoneFeatureLink
import dev.hypervivopods.panel.config.ConfigManager
import dev.hypervivopods.panel.pods.NoiseControlMode
import dev.hypervivopods.panel.pods.VivoProtocol
import dev.hypervivopods.panel.pods.FindEarbudsState
import dev.hypervivopods.panel.pods.WearStatus
import dev.hypervivopods.panel.ui.components.AncSwitch
import dev.hypervivopods.panel.ui.components.PodStatus
import dev.hypervivopods.panel.ui.components.PreferenceArrowIcon
import dev.hypervivopods.panel.utils.miuiStrongToast.data.BatteryParams
import dev.hypervivopods.panel.ui.components.AppearanceButton
import dev.hypervivopods.panel.ui.components.AppearanceCard
import dev.hypervivopods.panel.ui.components.AppearanceDialog
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults
import dev.hypervivopods.panel.ui.components.AppearanceDropdown
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

@Composable
fun PodDetailPage(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    bottomContentPadding: Dp = 16.dp,
    podName: String,
    connected: Boolean = true,
    batteryParams: BatteryParams,
    wearStatus: WearStatus = WearStatus(),
    ancMode: NoiseControlMode,
    onAncModeChange: (NoiseControlMode) -> Unit,
    ancSupported: Boolean = true,
    smartAncLevel: NoiseControlMode? = null,
    transparencyVocalEnhancement: Boolean = false,
    onTransparencyVocalEnhancementChange: (Boolean) -> Unit = {},
    gameMode: Boolean = false,
    gameModeSupported: Boolean = false,
    onGameModeChange: (Boolean) -> Unit = {},
    /** vivo wear detection (0x0103). Null = the buds have not reported yet. */
    wearMonitor: Boolean? = null,
    wearMonitorSupported: Boolean = false,
    onWearMonitorChange: (Boolean) -> Unit = {},
    /** vivo hearing protection (0x0152). Null = not reported yet. */
    hearingProtection: Boolean? = null,
    hearingProtectionSupported: Boolean = false,
    onHearingProtectionChange: (Boolean) -> Unit = {},
    spatialAudioMode: Int = ConfigManager.SPATIAL_AUDIO_OFF,
    onSpatialAudioModeChange: (Int) -> Unit = {},
    dualDeviceConnection: Boolean = false,
    onDualDeviceConnectionChange: (Boolean) -> Unit = {},
    multiDevices: List<VivoProtocol.MultiDevice> = emptyList(),
    onVivoMultiDeviceConnect: (String, Boolean) -> Unit = { _, _ -> },
    onVivoMultiDeviceRemove: (String) -> Unit = {},
    findEarbudsState: FindEarbudsState = FindEarbudsState.IDLE,
    onFindEarbudsChange: ((Boolean) -> Unit)? = null,
    hiResAudio: Boolean = false,
    hiResSupported: Boolean = false,
    hiResMutexWithSpatialAudio: Boolean = false,
    onHiResChange: (Boolean) -> Unit = {},
    spatialAudioSupported: Boolean = false,
    spatialSoundSupported: Boolean = false,
    adaptiveModeEnabled: Boolean = true,
    ancSubModesEnabled: Boolean = true,
    equalizerVisible: Boolean = false,
    dualDeviceSupported: Boolean = false,
    onOpenEqualizer: () -> Unit = {},
    gesturesVisible: Boolean = false,
    onOpenGestures: () -> Unit = {},
    onOpenMoreFeatures: () -> Unit,
    boxImagePath: String? = null,
    modelFile: File? = null,
    artworkActive: Boolean = true,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    if (isLandscape) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .padding(contentPadding)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                EarphoneHeroArtwork(
                    boxImagePath = boxImagePath,
                    modelFile = modelFile,
                    description = podName,
                    isActive = artworkActive,
                    showStaticWhileLoading = false,
                    modifier = Modifier
                        .fillMaxWidth(0.82f)
                        .widthIn(max = 360.dp),
                )
                Text(
                    text = podName,
                    modifier = Modifier.padding(top = 12.dp),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PodControls(
                    connected = connected,
                    batteryParams = batteryParams,
                    wearStatus = wearStatus,
                    ancMode = ancMode,
                    onAncModeChange = onAncModeChange,
                    ancSupported = ancSupported,
                    smartAncLevel = smartAncLevel,
                    transparencyVocalEnhancement = transparencyVocalEnhancement,
                    onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange,
                    gameMode = gameMode,
                    gameModeSupported = gameModeSupported,
                    onGameModeChange = onGameModeChange,
                    wearMonitor = wearMonitor,
                    wearMonitorSupported = wearMonitorSupported,
                    onWearMonitorChange = onWearMonitorChange,
                    hearingProtection = hearingProtection,
                    hearingProtectionSupported = hearingProtectionSupported,
                    onHearingProtectionChange = onHearingProtectionChange,
                    spatialAudioMode = spatialAudioMode,
                    onSpatialAudioModeChange = onSpatialAudioModeChange,
                    dualDeviceConnection = dualDeviceConnection,
                    onDualDeviceConnectionChange = onDualDeviceConnectionChange,
                    multiDevices = multiDevices,
                    onVivoMultiDeviceConnect = onVivoMultiDeviceConnect,
                    onVivoMultiDeviceRemove = onVivoMultiDeviceRemove,
                    findEarbudsState = findEarbudsState,
                    onFindEarbudsChange = onFindEarbudsChange,
                    hiResAudio = hiResAudio,
                    hiResSupported = hiResSupported,
                    hiResMutexWithSpatialAudio = hiResMutexWithSpatialAudio,
                    onHiResChange = onHiResChange,
                    spatialAudioSupported = spatialAudioSupported,
                    spatialSoundSupported = spatialSoundSupported,
                    adaptiveModeEnabled = adaptiveModeEnabled,
                    ancSubModesEnabled = ancSubModesEnabled,
                    equalizerVisible = equalizerVisible,
                    dualDeviceSupported = dualDeviceSupported,
                    onOpenEqualizer = onOpenEqualizer,
                    gesturesVisible = gesturesVisible,
                    onOpenGestures = onOpenGestures,
                    onOpenMoreFeatures = onOpenMoreFeatures,
                    bottomContentPadding = bottomContentPadding
                )
            }
        }
        return
    }

    val scrollState = rememberScrollState()
    val topPaddingPx = with(LocalDensity.current) { contentPadding.calculateTopPadding().roundToPx() }
    var artworkHeight by remember { mutableIntStateOf(0) }
    val artworkVisible by remember(scrollState, topPaddingPx) {
        derivedStateOf { scrollState.value < topPaddingPx + artworkHeight }
    }

    // Keep the artwork and its renderer composed when they scroll offscreen.
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(scrollState).padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        EarphoneHeroArtwork(
            boxImagePath = boxImagePath,
            modelFile = modelFile,
            description = podName,
            isActive = artworkActive && artworkVisible,
            showStaticWhileLoading = false,
            modifier = Modifier
                .fillMaxWidth(0.7f)
                .onSizeChanged { artworkHeight = it.height }
                .padding(vertical = 16.dp),
        )

        PodControls(
            connected = connected,
            batteryParams = batteryParams,
            wearStatus = wearStatus,
            ancMode = ancMode,
            onAncModeChange = onAncModeChange,
            ancSupported = ancSupported,
            smartAncLevel = smartAncLevel,
            transparencyVocalEnhancement = transparencyVocalEnhancement,
            onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange,
            gameMode = gameMode,
            gameModeSupported = gameModeSupported,
            onGameModeChange = onGameModeChange,
            wearMonitor = wearMonitor,
            wearMonitorSupported = wearMonitorSupported,
            onWearMonitorChange = onWearMonitorChange,
            hearingProtection = hearingProtection,
            hearingProtectionSupported = hearingProtectionSupported,
            onHearingProtectionChange = onHearingProtectionChange,
            spatialAudioMode = spatialAudioMode,
            onSpatialAudioModeChange = onSpatialAudioModeChange,
            dualDeviceConnection = dualDeviceConnection,
            onDualDeviceConnectionChange = onDualDeviceConnectionChange,
            multiDevices = multiDevices,
            onVivoMultiDeviceConnect = onVivoMultiDeviceConnect,
            onVivoMultiDeviceRemove = onVivoMultiDeviceRemove,
            findEarbudsState = findEarbudsState,
            onFindEarbudsChange = onFindEarbudsChange,
            hiResAudio = hiResAudio,
            hiResSupported = hiResSupported,
            hiResMutexWithSpatialAudio = hiResMutexWithSpatialAudio,
            onHiResChange = onHiResChange,
            spatialAudioSupported = spatialAudioSupported,
            spatialSoundSupported = spatialSoundSupported,
            adaptiveModeEnabled = adaptiveModeEnabled,
            ancSubModesEnabled = ancSubModesEnabled,
            equalizerVisible = equalizerVisible,
            dualDeviceSupported = dualDeviceSupported,
            onOpenEqualizer = onOpenEqualizer,
            gesturesVisible = gesturesVisible,
            onOpenGestures = onOpenGestures,
            onOpenMoreFeatures = onOpenMoreFeatures,
            bottomContentPadding = bottomContentPadding
        )
    }
}

@Composable
private fun PodControls(
    connected: Boolean,
    batteryParams: BatteryParams,
    wearStatus: WearStatus,
    ancMode: NoiseControlMode,
    onAncModeChange: (NoiseControlMode) -> Unit,
    ancSupported: Boolean,
    smartAncLevel: NoiseControlMode?,
    transparencyVocalEnhancement: Boolean,
    onTransparencyVocalEnhancementChange: (Boolean) -> Unit,
    gameMode: Boolean,
    gameModeSupported: Boolean,
    onGameModeChange: (Boolean) -> Unit,
    wearMonitor: Boolean?,
    wearMonitorSupported: Boolean,
    onWearMonitorChange: (Boolean) -> Unit,
    hearingProtection: Boolean?,
    hearingProtectionSupported: Boolean,
    onHearingProtectionChange: (Boolean) -> Unit,
    spatialAudioMode: Int,
    onSpatialAudioModeChange: (Int) -> Unit,
    dualDeviceConnection: Boolean,
    onDualDeviceConnectionChange: (Boolean) -> Unit,
    multiDevices: List<VivoProtocol.MultiDevice>,
    onVivoMultiDeviceConnect: (String, Boolean) -> Unit,
    onVivoMultiDeviceRemove: (String) -> Unit,
    findEarbudsState: FindEarbudsState,
    onFindEarbudsChange: ((Boolean) -> Unit)?,
    hiResAudio: Boolean,
    hiResSupported: Boolean,
    hiResMutexWithSpatialAudio: Boolean,
    onHiResChange: (Boolean) -> Unit,
    spatialAudioSupported: Boolean,
    spatialSoundSupported: Boolean,
    adaptiveModeEnabled: Boolean,
    ancSubModesEnabled: Boolean,
    equalizerVisible: Boolean,
    dualDeviceSupported: Boolean,
    onOpenEqualizer: () -> Unit,
    gesturesVisible: Boolean,
    onOpenGestures: () -> Unit,
    onOpenMoreFeatures: () -> Unit,
    bottomContentPadding: Dp
) {
    val context = LocalContext.current
    // vivo has no global on/off over GAIA: the switch reflects whether a SECOND device is
    // actually connected, so turning it on with none present cannot do anything.
    val hasSecondDevice = multiDevices.any { it.connected && !it.isLocal }
    val spatialAudioValues = listOf(
        ConfigManager.SPATIAL_AUDIO_OFF,
        ConfigManager.SPATIAL_AUDIO_FIXED,
        ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
    )

    AppearanceCard(
        modifier = Modifier.padding(horizontal = 12.dp)
    ) {
        if (connected) {
            PodStatus(
                batteryParams = batteryParams,
                wearStatus = wearStatus,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
            )
        } else {
            Text(
                text = stringResource(R.string.earphone_disconnected),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
    }

    if (ancSupported) {
        AppearanceCard(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp).alpha(if (connected) 1f else 0.55f)
        ) {
            AncSwitch(
                enabled = connected,
                ancStatus = ancMode,
                onAncModeChange = onAncModeChange,
                smartAncLevel = smartAncLevel,
                adaptiveModeEnabled = adaptiveModeEnabled,
                ancSubModesEnabled = ancSubModesEnabled,
                transparencyVocalEnhancement = transparencyVocalEnhancement,
                onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange
            )
        }
    }

    AppearanceCard(
        modifier = Modifier.padding(horizontal = 12.dp)
    ) {
        if (gameModeSupported) {
            SwitchPreference(
                title = stringResource(R.string.game_mode),
                summary = stringResource(R.string.game_mode_summary),
                enabled = connected,
                checked = gameMode,
                onCheckedChange = onGameModeChange
            )
        }
        if (wearMonitorSupported) {
            SwitchPreference(
                title = stringResource(R.string.wear_monitor),
                summary = stringResource(R.string.wear_monitor_summary),
                enabled = connected,
                // null = the buds have not answered 0x0103 yet; show "off" rather than a guess.
                checked = wearMonitor == true,
                onCheckedChange = onWearMonitorChange
            )
        }
        if (hearingProtectionSupported) {
            SwitchPreference(
                title = stringResource(R.string.hearing_protection),
                summary = stringResource(R.string.hearing_protection_summary),
                enabled = connected,
                checked = hearingProtection == true,
                onCheckedChange = onHearingProtectionChange
            )
        }
        if (hiResSupported) {
            val spatialOn = spatialAudioMode != ConfigManager.SPATIAL_AUDIO_OFF
            val blockedBySpatial = hiResMutexWithSpatialAudio && spatialOn && !hiResAudio
            HiResSwitchPreference(
                title = stringResource(R.string.hi_res_audio),
                summary = stringResource(
                    if (blockedBySpatial) R.string.hi_res_audio_mutex_summary else R.string.hi_res_audio_summary
                ),
                checked = hiResAudio,
                enabled = connected && !blockedBySpatial,
                onCheckedChange = onHiResChange
            )
        }
        if (spatialAudioSupported) {
            val spatialAudioOptions = listOf(
                stringResource(R.string.off),
                stringResource(R.string.spatial_audio_fixed),
                stringResource(R.string.spatial_audio_head_tracking),
            )
            AppearanceDropdown(
                title = stringResource(R.string.spatial_audio),
                summary = stringResource(R.string.spatial_audio_summary),
                enabled = connected,
                items = spatialAudioOptions,
                selectedIndex = spatialAudioValues.indexOf(spatialAudioMode).coerceAtLeast(0),
                onSelectedIndexChange = { onSpatialAudioModeChange(spatialAudioValues[it]) }
            )
        }
        if (spatialSoundSupported) {
            SwitchPreference(
                enabled = connected,
                title = stringResource(R.string.spatial_sound),
                summary = stringResource(if (spatialAudioMode != ConfigManager.SPATIAL_AUDIO_OFF) R.string.enabled else R.string.off),
                checked = spatialAudioMode != ConfigManager.SPATIAL_AUDIO_OFF,
                onCheckedChange = {
                    onSpatialAudioModeChange(if (it) ConfigManager.SPATIAL_AUDIO_FIXED else ConfigManager.SPATIAL_AUDIO_OFF)
                }
            )
        }
        if (equalizerVisible) {
            BasicComponent(
                enabled = connected,
                title = stringResource(R.string.eq_preset_title),
                summary = stringResource(R.string.eq_preset_summary),
                onClick = onOpenEqualizer,
                endActions = { PreferenceArrowIcon() },
            )
        }
        if (gesturesVisible) {
            EarphoneFeatureLink(title = R.string.gesture_title, enabled = connected, onOpen = onOpenGestures)
        }
        if (dualDeviceSupported) {
            SwitchPreference(
                enabled = connected,
                title = stringResource(R.string.dual_device_connection),
                summary = stringResource(if (dualDeviceConnection) R.string.enabled else R.string.off),
                checked = dualDeviceConnection,
                onCheckedChange = { on ->
                    // Only vivo reports a device list; for OPPO this stays empty and the
                    // switch keeps its original meaning.
                    if (on && multiDevices.isNotEmpty() && !hasSecondDevice) {
                        Toast.makeText(
                            context,
                            R.string.multi_device_second_hint,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    onDualDeviceConnectionChange(on)
                }
            )
            // vivo/iQOO buds report their remembered multi-device list via 0x8249. Show it
            // so the user can connect/disconnect/remove a second device without the vivo app.
            VivoMultiDeviceList(
                devices = multiDevices,
                enabled = connected,
                onConnect = onVivoMultiDeviceConnect,
                onRemove = onVivoMultiDeviceRemove,
            )
        }
        if (onFindEarbudsChange != null) {
            FindEarbudsPreference(connected, findEarbudsState, onFindEarbudsChange)
        }
    }

    AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
        EarphoneFeatureLink(R.string.earphone_more_features, enabled = connected, onOpen = onOpenMoreFeatures)
    }

    androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(bottomContentPadding))
}

@Composable
private fun FindEarbudsPreference(
    connected: Boolean,
    state: FindEarbudsState,
    onRingingChange: (Boolean) -> Unit,
) {
    var showConfirmation by remember(connected, state) { mutableStateOf(false) }
    BasicComponent(
        enabled = connected && (state == FindEarbudsState.IDLE || state == FindEarbudsState.RINGING),
        title = stringResource(R.string.find_earbuds),
        summary = stringResource(
            when (state) {
                FindEarbudsState.IDLE -> R.string.find_earbuds_play
                FindEarbudsState.STARTING -> R.string.find_earbuds_starting
                FindEarbudsState.RINGING -> R.string.find_earbuds_stop
                FindEarbudsState.STOPPING -> R.string.find_earbuds_stopping
            },
        ),
        onClick = {
            if (state == FindEarbudsState.RINGING) onRingingChange(false)
            if (state == FindEarbudsState.IDLE) showConfirmation = true
        },
    )
    AppearanceDialog(
        show = showConfirmation,
        title = stringResource(R.string.find_earbuds),
        summary = stringResource(R.string.find_earbuds_warning),
        onDismissRequest = { showConfirmation = false },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppearanceButton(
                text = stringResource(R.string.cancel),
                modifier = Modifier.weight(1f),
                onClick = { showConfirmation = false },
            )
            AppearanceButton(
                text = stringResource(R.string.find_earbuds_play),
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
                onClick = {
                    showConfirmation = false
                    onRingingChange(true)
                },
            )
        }
    }
}

/**
 * Hi-Res switch with the official HI-RES WIRELESS badge right next to the title.
 * [SwitchPreference] only takes a plain-string title (a badge could only go to the far left
 * or beside the switch), so this mirrors it on top of the content-slot [BasicComponent].
 */
@Composable
private fun HiResSwitchPreference(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val currentOnCheckedChange by rememberUpdatedState(onCheckedChange)
    // BasicComponentColors.color(enabled) is internal to miuix; pick the field directly.
    val titleColors = BasicComponentDefaults.titleColor()
    val summaryColors = BasicComponentDefaults.summaryColor()
    val titleColor = if (enabled) titleColors.color else titleColors.disabledColor
    val summaryColor = if (enabled) summaryColors.color else summaryColors.disabledColor
    BasicComponent(
        endActions = {
            Switch(
                checked = checked,
                onCheckedChange = currentOnCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.switchColors(),
            )
        },
        onClick = { if (enabled) onCheckedChange(!checked) },
        role = Role.Switch,
        enabled = enabled,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = titleColor,
            )
            Image(
                painter = painterResource(R.drawable.ic_hires_badge),
                contentDescription = null,
                modifier = Modifier.padding(start = 6.dp).height(18.dp),
            )
        }
        Text(
            text = summary,
            fontSize = MiuixTheme.textStyles.body2.fontSize,
            color = summaryColor,
        )
    }
}

/**
 * vivo/iQOO multi-device management, matching the official earbuds app's horizontal
 * dual-connection strip (`layout/preference_dual_connection` + `layout/bluetooth_device_item`
 * in vivotws.apk) and the system-settings card strip:
 *
 * - one rounded card that holds everything, 16dp bottom margin
 * - 13sp card title "Dual-connection management"
 * - 16sp status line + 12sp description, 21dp horizontal padding
 * - a horizontally scrollable row of device cards: 52dp circular icon badge (shared
 *   official icon_dua vector + blue/gray tint), 12sp name, 10sp state, and "Remove" for
 *   non-host devices; the host card is not tappable
 * - tapping a card connects / disconnects it (the official app has no per-card button)
 */
@Composable
internal fun VivoMultiDeviceList(
    devices: List<VivoProtocol.MultiDevice>,
    enabled: Boolean,
    onConnect: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit,
) {
    val ordered = remember(devices) {
        devices.sortedWith(compareByDescending<VivoProtocol.MultiDevice> { it.isLocal }
            .thenByDescending { it.connected })
    }
    AppearanceCard(
        modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp),
        // The official layout carries its own 12/21/24dp insets, so drop the card's.
        insideMargin = PaddingValues(0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 14.dp, top = 16.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.multi_device_manage_title),
                fontSize = 13.sp,
                color = BasicComponentDefaults.titleColor().color,
                modifier = Modifier.weight(1f),
            )
        }
        Column(modifier = Modifier.padding(horizontal = 21.dp)) {
            Text(
                text = stringResource(R.string.multi_device_status_connected),
                fontSize = 16.sp,
                color = BasicComponentDefaults.titleColor().color,
            )
            Text(
                text = stringResource(R.string.multi_device_desc),
                fontSize = 12.sp,
                color = BasicComponentDefaults.summaryColor().color,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )
        }
        if (ordered.isEmpty()) {
            Text(
                text = stringResource(R.string.multi_device_empty),
                fontSize = 14.sp,
                color = BasicComponentDefaults.summaryColor().color,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            )
        }
        if (ordered.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ordered.forEach { device ->
                    VivoMultiDeviceCard(
                        device = device,
                        enabled = enabled,
                        onConnect = onConnect,
                        onRemove = onRemove,
                    )
                }
            }
        }
    }
}

@Composable
private fun VivoMultiDeviceCard(
    device: VivoProtocol.MultiDevice,
    enabled: Boolean,
    onConnect: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit,
) {
    val titleColor = BasicComponentDefaults.titleColor().color
    val summaryColor = BasicComponentDefaults.summaryColor().color
    // 与系统设置页横向卡片条共用同一分类与同一套官方 icon_dua 矢量图标，
    // 保证 App 内与系统设置里的设备图标完全一致。
    val deviceKind = remember(device.name, device.cod, device.isLocal) {
        VivoProtocol.iconKind(device)
    }
    val icon = when (deviceKind) {
        VivoProtocol.ICON_KIND_COMPUTER -> R.drawable.ic_vivo_dual_computer
        VivoProtocol.ICON_KIND_PAD -> R.drawable.ic_vivo_dual_tablet
        VivoProtocol.ICON_KIND_DEFAULT -> R.drawable.ic_vivo_dual_default
        else -> R.drawable.ic_vivo_dual_phone
    }
    val accent = MiuixTheme.colorScheme.primary
    val iconTint = if (device.connected) accent else summaryColor
    val circleColor = if (device.connected) accent.copy(alpha = 0.16f) else titleColor.copy(alpha = 0.08f)
    // Tap a card to toggle its connection; the host card is never actionable.
    val cardClick = if (enabled && !device.isLocal) {
        Modifier.clickable { onConnect(device.address, !device.connected) }
    } else {
        Modifier
    }
    Column(
        modifier = Modifier
            .width(96.dp)
            .then(cardClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(circleColor),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                colorFilter = ColorFilter.tint(iconTint),
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text = when {
                device.isLocal -> stringResource(R.string.multi_device_this_phone)
                device.name.isNotBlank() -> device.name
                else -> device.address
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) titleColor else titleColor.copy(alpha = 0.4f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        )
        Text(
            text = stringResource(
                when {
                    device.isLocal -> R.string.multi_device_host
                    device.connected -> R.string.multi_device_row_connected
                    else -> R.string.multi_device_row_paired
                },
            ),
            fontSize = 10.sp,
            color = summaryColor,
            maxLines = 1,
        )
        if (device.isLocal) {
            Text(
                text = stringResource(R.string.multi_device_chip_this_device),
                fontSize = 10.sp,
                color = summaryColor,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .background(
                        color = MiuixTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        } else {
            Text(
                text = stringResource(R.string.multi_device_remove),
                fontSize = 11.sp,
                color = if (enabled) titleColor.copy(alpha = 0.75f) else titleColor.copy(alpha = 0.3f),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled) { onRemove(device.address) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
