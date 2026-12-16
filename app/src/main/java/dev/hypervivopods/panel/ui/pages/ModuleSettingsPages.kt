package dev.hypervivopods.panel.ui.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.config.ConfigManager
import dev.hypervivopods.panel.ui.components.AppearanceAction
import dev.hypervivopods.panel.ui.components.AppearanceCard
import dev.hypervivopods.panel.ui.components.AppearanceDropdown
import dev.hypervivopods.panel.ui.components.AppearanceMultiDropdown
import dev.hypervivopods.panel.ui.components.AppearancePage
import dev.hypervivopods.panel.ui.components.AppearanceTextField
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

@Composable
internal fun FocusNotificationSettingsPage(
    focusNotification: MutableState<Boolean>,
    onFocusNotificationChange: (Boolean) -> Unit,
    focusNotificationQuickActions: MutableState<Boolean>,
    onFocusNotificationQuickActionsChange: (Boolean) -> Unit,
    showFocusOnConnect: Boolean,
    onShowFocusOnConnectChange: (Boolean) -> Unit,
    showFocusWhenInEar: Boolean,
    onShowFocusWhenInEarChange: (Boolean) -> Unit,
    notificationClickAction: MutableState<Int>,
    onNotificationClickActionChange: (Int) -> Unit,
    moreClickAction: MutableState<Int>,
    onMoreClickActionChange: (Int) -> Unit,
    onDebugShowFocusNotification: () -> Unit,
    onBack: () -> Unit,
) {
    val notificationClickActionValues = listOf(
        ConfigManager.NOTIFICATION_CLICK_MODULE_POPUP,
        ConfigManager.NOTIFICATION_CLICK_SYSTEM_SETTINGS,
    )
    val notificationClickActionOptions = listOf(
        stringResource(R.string.notification_click_module_popup),
        stringResource(R.string.click_action_system_settings),
    )
    val moreClickActionValues = listOf(
        ConfigManager.MORE_CLICK_SYSTEM_SETTINGS,
        ConfigManager.MORE_CLICK_MODULE,
    )
    val moreClickActionOptions = listOf(
        stringResource(R.string.click_action_system_settings),
        stringResource(R.string.click_action_module),
    )
    val expandSpec: FiniteAnimationSpec<IntSize> =
        folmeSpring(damping = 0.9f, response = 0.3f)
    val shrinkSpec: FiniteAnimationSpec<IntSize> =
        folmeSpring(damping = 1.0f, response = 0.3f)

    val opensModulePopup = notificationClickAction.value == ConfigManager.NOTIFICATION_CLICK_MODULE_POPUP

    AppearancePage(title = stringResource(R.string.focus_notification), onBack = onBack) {
        item {
            SmallTitle(text = stringResource(R.string.focus_notification))
            AppearanceCard {
                SwitchPreference(
                    title = stringResource(R.string.focus_notification),
                    summary = stringResource(R.string.focus_notification_summary),
                    checked = focusNotification.value,
                    onCheckedChange = { onFocusNotificationChange(it) }
                )
                AnimatedVisibility(
                    visible = focusNotification.value,
                    enter = expandVertically(
                        animationSpec = expandSpec,
                        expandFrom = Alignment.Top,
                    ) + fadeIn(animationSpec = tween(220, delayMillis = 40)),
                    exit = shrinkVertically(
                        animationSpec = shrinkSpec,
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(animationSpec = tween(120)),
                ) {
                    Column {
                        SwitchPreference(
                            title = stringResource(R.string.show_focus_on_connect),
                            summary = stringResource(R.string.show_focus_on_connect_summary),
                            checked = showFocusOnConnect,
                            onCheckedChange = onShowFocusOnConnectChange,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.show_focus_when_in_ear),
                            summary = stringResource(R.string.show_focus_when_in_ear_summary),
                            checked = showFocusWhenInEar,
                            onCheckedChange = onShowFocusWhenInEarChange,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.focus_notification_quick_actions),
                            checked = focusNotificationQuickActions.value,
                            onCheckedChange = onFocusNotificationQuickActionsChange,
                        )
                        AppearanceDropdown(
                            title = stringResource(R.string.notification_click_action),
                            summary = stringResource(R.string.notification_click_action_summary),
                            items = notificationClickActionOptions,
                            selectedIndex = notificationClickActionValues.indexOf(notificationClickAction.value).coerceAtLeast(0),
                            onSelectedIndexChange = { onNotificationClickActionChange(notificationClickActionValues[it]) }
                        )
                        AnimatedVisibility(
                            visible = opensModulePopup,
                            enter = expandVertically(
                                animationSpec = expandSpec,
                                expandFrom = Alignment.Top,
                            ) + fadeIn(animationSpec = tween(220, delayMillis = 40)),
                            exit = shrinkVertically(
                                animationSpec = shrinkSpec,
                                shrinkTowards = Alignment.Top,
                            ) + fadeOut(animationSpec = tween(120)),
                        ) {
                            AppearanceDropdown(
                                title = stringResource(R.string.more_click_action),
                                summary = stringResource(R.string.more_click_action_summary),
                                items = moreClickActionOptions,
                                selectedIndex = moreClickActionValues.indexOf(moreClickAction.value).coerceAtLeast(0),
                                onSelectedIndexChange = { onMoreClickActionChange(moreClickActionValues[it]) }
                            )
                        }
                    }
                }
            }
        }
        item {
            SmallTitle(text = stringResource(R.string.debug_section))
            AppearanceCard {
                AppearanceAction(
                    title = stringResource(R.string.debug_show_focus_notification),
                    onClick = onDebugShowFocusNotification,
                )
            }
        }
    }
}

@Composable
internal fun DeviceInterconnectionSettingsPage(
    milinkEnabled: MutableState<Boolean>,
    onMilinkEnabledChange: (Boolean) -> Unit,
    milinkCardFeatures: MutableState<Set<Int>>,
    onMilinkCardFeaturesChange: (Set<Int>) -> Unit,
    fakeDeviceId: MutableState<String>,
    onFakeDeviceIdChange: (String) -> Unit,
    fakeSupportCaps: MutableState<String>,
    onFakeSupportCapsChange: (String) -> Unit,
    onRestartScope: () -> Unit,
    onBack: () -> Unit,
) {
    val milinkCardFeatureOptions = listOf(
        ConfigManager.MILINK_CARD_GAME_MODE to stringResource(R.string.game_mode),
        ConfigManager.MILINK_CARD_FIND_EARBUDS to stringResource(R.string.find_earbuds),
        ConfigManager.MILINK_CARD_SPATIAL_AUDIO to stringResource(R.string.spatial_audio),
    )
    val milinkCardFeatureItems = milinkCardFeatureOptions.map { (value, text) ->
        DropdownItem(
            text = text,
            selected = value in milinkCardFeatures.value,
            onClick = {
                val selected = milinkCardFeatures.value
                val updated = when {
                    value in selected -> selected - value
                    value == ConfigManager.MILINK_CARD_GAME_MODE ->
                        selected - ConfigManager.MILINK_CARD_FIND_EARBUDS + value
                    value == ConfigManager.MILINK_CARD_FIND_EARBUDS ->
                        selected - ConfigManager.MILINK_CARD_GAME_MODE + value
                    else -> selected + value
                }
                onMilinkCardFeaturesChange(updated)
            },
        )
    }

    AppearancePage(
        title = stringResource(R.string.settings_device_interconnection),
        onBack = onBack,
        actions = {
            GlassIconButton(onClick = onRestartScope) {
                Icon(
                    rememberSymbolPainter(MiuixIcons.Symbol.Refresh),
                    stringResource(R.string.restart_scope_title),
                )
            }
        },
    ) {
        item {
            AppearanceCard {
                BasicComponent(
                    title = stringResource(R.string.device_interconnection_restart_hint),
                )
            }
        }
        item {
            AppearanceCard {
                SwitchPreference(
                    title = stringResource(R.string.milink_enabled),
                    summary = stringResource(R.string.milink_enabled_summary),
                    checked = milinkEnabled.value,
                    onCheckedChange = onMilinkEnabledChange,
                )
                AppearanceMultiDropdown(
                    title = stringResource(R.string.milink_card_features),
                    summary = stringResource(R.string.milink_card_features_summary),
                    items = milinkCardFeatureItems,
                )
            }
        }
        item {
            AppearanceCard {
                BasicComponent(
                    title = stringResource(R.string.settings_spoofing_parameters),
                    summary = stringResource(R.string.fake_device_id_summary),
                )
                AppearanceTextField(
                    value = fakeDeviceId.value,
                    onValueChange = { onFakeDeviceIdChange(it.trim()) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
                BasicComponent(
                    title = stringResource(R.string.fake_support_caps),
                    summary = stringResource(R.string.fake_support_caps_summary),
                )
                AppearanceTextField(
                    value = fakeSupportCaps.value,
                    onValueChange = { onFakeSupportCapsChange(it.trim()) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        }
    }
}

@Composable
internal fun BehaviorSettingsPage(
    autoSwitchAudioOutput: Boolean,
    onAutoSwitchAudioOutputChange: (Boolean) -> Unit,
    autoGameMode: MutableState<Boolean>,
    onAutoGameModeChange: (Boolean) -> Unit,
    forceHeadsetIcon: MutableState<Boolean>,
    onForceHeadsetIconChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    AppearancePage(title = stringResource(R.string.settings_behavior), onBack = onBack) {
        item {
            AppearanceCard {
                SwitchPreference(
                    title = stringResource(R.string.auto_game_mode),
                    checked = autoGameMode.value,
                    onCheckedChange = onAutoGameModeChange,
                )
                SwitchPreference(
                    title = stringResource(R.string.auto_switch_audio_output),
                    summary = stringResource(R.string.auto_switch_audio_output_summary),
                    checked = autoSwitchAudioOutput,
                    onCheckedChange = onAutoSwitchAudioOutputChange,
                )
                SwitchPreference(
                    title = stringResource(R.string.force_headset_icon),
                    summary = stringResource(R.string.force_headset_icon_summary),
                    checked = forceHeadsetIcon.value,
                    onCheckedChange = onForceHeadsetIconChange,
                )
            }
        }
    }
}

@Composable
internal fun SuperIslandSettingsPage(
    showConnectionBatteryIsland: Boolean,
    onShowConnectionBatteryIslandChange: (Boolean) -> Unit,
    showIslandOnConnect: Boolean,
    onShowIslandOnConnectChange: (Boolean) -> Unit,
    temporaryBatteryIslandDurationSeconds: Int,
    onTemporaryBatteryIslandDurationChange: (Int) -> Unit,
    showIslandWhenInEar: Boolean,
    onShowIslandWhenInEarChange: (Boolean) -> Unit,
    onDebugShowIsland: () -> Unit,
    onBack: () -> Unit,
) {
    val durationOptions = ConfigManager.TEMPORARY_BATTERY_ISLAND_DURATION_OPTIONS
    val durationLabels = durationOptions.map {
        stringResource(R.string.temporary_battery_island_duration_seconds, it)
    }
    val selectedDurationIndex = durationOptions.indexOf(
        ConfigManager.normalizeTemporaryBatteryIslandDuration(temporaryBatteryIslandDurationSeconds),
    )

    AppearancePage(title = stringResource(R.string.super_island), onBack = onBack) {
        item {
            AppearanceCard {
                SwitchPreference(
                    title = stringResource(R.string.show_connection_battery_island),
                    summary = stringResource(R.string.show_connection_battery_island_summary),
                    checked = showConnectionBatteryIsland,
                    onCheckedChange = onShowConnectionBatteryIslandChange,
                )
                SwitchPreference(
                    title = stringResource(R.string.show_island_on_connect),
                    summary = stringResource(R.string.show_island_on_connect_summary),
                    checked = showIslandOnConnect,
                    enabled = showConnectionBatteryIsland,
                    onCheckedChange = onShowIslandOnConnectChange,
                )
                AppearanceDropdown(
                    title = stringResource(R.string.temporary_battery_island_duration),
                    items = durationLabels,
                    selectedIndex = selectedDurationIndex,
                    onSelectedIndexChange = { onTemporaryBatteryIslandDurationChange(durationOptions[it]) },
                    enabled = showConnectionBatteryIsland,
                )
                SwitchPreference(
                    title = stringResource(R.string.show_island_when_in_ear),
                    summary = stringResource(R.string.show_island_when_in_ear_summary),
                    checked = showIslandWhenInEar,
                    onCheckedChange = onShowIslandWhenInEarChange,
                )
            }
        }
        item {
            SmallTitle(text = stringResource(R.string.debug_section))
            AppearanceCard {
                AppearanceAction(
                    title = stringResource(R.string.debug_show_super_island),
                    onClick = onDebugShowIsland,
                )
            }
        }
    }
}

@Composable
internal fun MiscellaneousSettingsPage(
    desktopIconHidden: MutableState<Boolean>,
    onDesktopIconHiddenChange: (Boolean) -> Unit,
    logLevel: MutableState<Int>,
    onLogLevelChange: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val logLevelValues = listOf(ConfigManager.LOG_LEVEL_OFF, ConfigManager.LOG_LEVEL_BASIC, ConfigManager.LOG_LEVEL_DEBUG)
    val logLevelOptions = listOf(
        stringResource(R.string.log_level_off),
        stringResource(R.string.log_level_basic),
        stringResource(R.string.log_level_debug),
    )

    AppearancePage(title = stringResource(R.string.settings_miscellaneous), onBack = onBack) {
        item {
            AppearanceCard {
                AppearanceDropdown(
                    title = stringResource(R.string.log_level),
                    summary = stringResource(R.string.log_level_summary),
                    items = logLevelOptions,
                    selectedIndex = logLevelValues.indexOf(logLevel.value).coerceAtLeast(0),
                    onSelectedIndexChange = { onLogLevelChange(logLevelValues[it]) }
                )
                SwitchPreference(
                    title = stringResource(R.string.hide_desktop_icon),
                    summary = stringResource(R.string.hide_desktop_icon_summary),
                    checked = desktopIconHidden.value,
                    onCheckedChange = { onDesktopIconHiddenChange(it) }
                )
            }
        }
    }
}
