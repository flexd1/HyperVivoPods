package dev.hypervivopods.panel.ui.pages

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.ui.MAX_WALLPAPER_BLUR_RADIUS
import dev.hypervivopods.panel.config.NotificationPopupBottom
import dev.hypervivopods.panel.ui.components.AppearanceAction
import dev.hypervivopods.panel.ui.components.AppearanceButton
import dev.hypervivopods.panel.ui.components.AppearanceCard
import dev.hypervivopods.panel.ui.components.AppearanceDropdown
import dev.hypervivopods.panel.ui.components.AppearancePage
import dev.hypervivopods.panel.ui.components.AppearanceWindowDialog
import dev.hypervivopods.panel.ui.components.WindowDialogGlass
import dev.hypervivopods.panel.ui.decodeBackgroundBitmap
import dev.hypervivopods.panel.ui.popup.ConnectionPopupSettings
import dev.hypervivopods.panel.ui.popup.MAX_POPUP_BLUR_RADIUS
import dev.hypervivopods.panel.ui.popup.PopupBackgroundImage
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ConnectionPopupSettingsPage(
    settings: ConnectionPopupSettings,
    onBack: () -> Unit,
    startAtAppearance: Boolean = false,
    onDebugShowPopup: () -> Unit = {},
    spatialAudioSupported: Boolean = false,
) {
    // The bottom quick-action row can only offer spatial audio on models whose capability flags
    // expose it (the buds otherwise render an empty card). Keep the user-facing options aligned
    // with what PopupActivity will actually draw.
    val popupBottomOptions = buildList {
        add(stringResource(R.string.notification_popup_bottom_none))   // None
        add(stringResource(R.string.game_mode))                        // GameMode
        if (spatialAudioSupported) {
            add(stringResource(R.string.spatial_audio))                // SpatialAudio
        }
    }
    val popupBottomValues = buildList {
        add(NotificationPopupBottom.None)
        add(NotificationPopupBottom.GameMode)
        if (spatialAudioSupported) add(NotificationPopupBottom.SpatialAudio)
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var canShowOverApps by remember(context) { mutableStateOf(Settings.canDrawOverlays(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canShowOverApps = Settings.canDrawOverlays(context)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        canShowOverApps = Settings.canDrawOverlays(context)
    }
    var showBackground by remember { mutableStateOf(false) }
    var showParameters by remember { mutableStateOf(false) }
    var draftBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var draftParameters by remember(settings) { mutableStateOf(settings.parameters) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun editBackground(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && showBackground) {
            editBackground {
                draftBitmap = withContext(Dispatchers.IO) { decodeBackgroundBitmap(context, uri) }
            }
        }
    }

    AppearancePage(
        title = stringResource(R.string.connection_popup_settings),
        onBack = onBack,
        listState = rememberLazyListState(initialFirstVisibleItemIndex = if (startAtAppearance) 1 else 0),
    ) {
        item {
            SmallTitle(text = stringResource(R.string.settings_behavior))
            AppearanceCard {
                SwitchPreference(
                    title = stringResource(R.string.connection_popup_toggle),
                    summary = stringResource(R.string.connection_popup_toggle_summary),
                    checked = settings.enabled,
                    onCheckedChange = settings::updateEnabled,
                )
                SwitchPreference(
                    title = stringResource(R.string.connection_popup_skip_landscape),
                    checked = settings.skipLandscape,
                    enabled = settings.enabled,
                    onCheckedChange = settings::updateSkipLandscape,
                )
                AppearanceDropdown(
                    title = stringResource(R.string.notification_popup_bottom_area),
                    summary = popupBottomOptions.getOrNull(
                        popupBottomValues.indexOf(settings.popupBottom).coerceAtLeast(0),
                    ),
                    items = popupBottomOptions,
                    selectedIndex = popupBottomValues.indexOf(settings.popupBottom).coerceAtLeast(0),
                    enabled = settings.enabled,
                    onSelectedIndexChange = { settings.updatePopupBottom(popupBottomValues[it]) },
                )
                if (settings.enabled && !canShowOverApps) {
                    AppearanceAction(
                        title = stringResource(R.string.connection_popup_overlay_permission),
                        summary = stringResource(R.string.connection_popup_overlay_permission_summary),
                        onClick = {
                            val intents = arrayOf(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                            )
                            val opened = intents.any { intent ->
                                runCatching { permissionLauncher.launch(intent) }
                                    .onFailure { Log.w("HyperVivoPods-Popup", "Could not open overlay settings", it) }
                                    .isSuccess
                            }
                            if (!opened) {
                                Toast.makeText(context, R.string.connection_popup_overlay_settings_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }
        item {
            SmallTitle(text = stringResource(R.string.connection_popup_appearance))
            AppearanceCard {
                AppearanceAction(
                    title = stringResource(R.string.connection_popup_background),
                    enabled = !settings.loading,
                    onClick = {
                        draftBitmap = settings.background
                        failed = false
                        showBackground = true
                    },
                )
                if (settings.background != null) {
                    AppearanceAction(
                        title = stringResource(R.string.connection_popup_image_parameters),
                        onClick = {
                            draftParameters = settings.parameters
                            showParameters = true
                        },
                    )
                }
                SwitchPreference(
                    title = stringResource(R.string.connection_popup_blur_behind),
                    checked = settings.blurBehind,
                    onCheckedChange = settings::updateBlurBehind,
                )
                SwitchPreference(
                    title = stringResource(R.string.connection_popup_glass),
                    checked = settings.glassEnabled,
                    onCheckedChange = settings::updateGlassEnabled,
                )
                if (settings.glassEnabled) {
                    AppearanceSlider(
                        title = stringResource(R.string.connection_popup_glass_transparency),
                        value = settings.glassTransparency,
                        max = 100,
                        onChange = { settings.glassTransparency = it },
                        onFinished = settings::saveGlassParameters,
                    )
                    AppearanceSlider(
                        title = stringResource(R.string.connection_popup_glass_radius),
                        value = settings.glassRadius,
                        max = MAX_POPUP_BLUR_RADIUS,
                        unit = " dp",
                        onChange = { settings.glassRadius = it },
                        onFinished = settings::saveGlassParameters,
                    )
                }
            }
        }
        item {
            SmallTitle(text = stringResource(R.string.debug_section))
            AppearanceCard {
                AppearanceAction(
                    title = stringResource(R.string.debug_show_connection_popup),
                    onClick = onDebugShowPopup,
                )
            }
        }
    }

    val glass = if (settings.glassEnabled) {
        WindowDialogGlass(settings.glassTransparency, settings.glassRadius.dp)
    } else null
    AppearanceWindowDialog(
        show = showBackground,
        title = stringResource(R.string.connection_popup_background),
        glass = glass,
        onDismissRequest = {
            if (!busy) showBackground = false
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val shape = RoundedCornerShape(20.dp)
            val bitmap = draftBitmap
            val label = stringResource(
                if (bitmap == null) R.string.connection_popup_add_image else R.string.earphone_artwork_replace,
            )
            Box(
                modifier = Modifier.widthIn(max = 204.dp)
                    .fillMaxWidth()
                    .aspectRatio(0.93f)
                    .clip(shape)
                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                    .border(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.15f), shape)
                    .clickable(enabled = !busy, role = Role.Button) {
                        try {
                            picker.launch(arrayOf("image/*"))
                        } catch (_: ActivityNotFoundException) {
                            failed = true
                        }
                    }
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap == null) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Image),
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                    )
                } else {
                    PopupBackgroundImage(bitmap, settings.parameters, Modifier.matchParentSize())
                }
            }
            if (failed) {
                Text(
                    text = stringResource(R.string.connection_popup_background_failed),
                    color = MiuixTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppearanceButton(
                    text = stringResource(R.string.earphone_artwork_clear_action),
                    onClick = {
                        failed = false
                        draftBitmap = null
                    },
                    enabled = !busy && bitmap != null,
                    modifier = Modifier.weight(1f),
                )
                AppearanceButton(
                    text = stringResource(R.string.save),
                    onClick = {
                        if (bitmap === settings.background) {
                            showBackground = false
                        } else {
                            editBackground {
                                settings.saveBackground(bitmap)
                                showBackground = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    role = GlassDialogButtonRole.Primary,
                )
            }
        }
    }

    AppearanceWindowDialog(
        show = showParameters,
        title = stringResource(R.string.connection_popup_image_parameters),
        glass = glass,
        onDismissRequest = { showParameters = false },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppearanceSlider(
                title = stringResource(R.string.connection_popup_image_blur),
                value = draftParameters.blur,
                max = MAX_WALLPAPER_BLUR_RADIUS.toInt(),
                unit = " dp",
                onChange = { draftParameters = draftParameters.copy(blur = it) },
                onFinished = {},
            )
            AppearanceSlider(
                title = stringResource(R.string.connection_popup_image_brightness),
                value = draftParameters.brightness,
                max = 100,
                onChange = { draftParameters = draftParameters.copy(brightness = it) },
                onFinished = {},
            )
            AppearanceSlider(
                title = stringResource(R.string.connection_popup_image_dark_brightness),
                value = draftParameters.darkBrightness,
                max = 100,
                onChange = { draftParameters = draftParameters.copy(darkBrightness = it) },
                onFinished = {},
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppearanceButton(
                    text = stringResource(R.string.cancel),
                    onClick = { showParameters = false },
                    modifier = Modifier.weight(1f),
                )
                AppearanceButton(
                    text = stringResource(R.string.save),
                    onClick = {
                        settings.saveParameters(draftParameters)
                        showParameters = false
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                )
            }
        }
    }
}
