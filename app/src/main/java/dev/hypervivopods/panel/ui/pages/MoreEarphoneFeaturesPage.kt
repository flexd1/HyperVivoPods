package dev.hypervivopods.panel.ui.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.pods.CalibrationCapability
import dev.hypervivopods.panel.ui.components.EarphoneFeatureLink
import dev.hypervivopods.panel.ui.components.AppearanceCard
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle

/**
 * Read-only device identity shown on the "more features" page, mirroring the official vivo app's
 * `DeviceInfoActivity` (model / firmware / serial / MAC). All values come from GAIA
 * 0x021B / 0x021C / 0x0215, which the buds only answer when asked.
 */
internal data class VivoDeviceInfo(
    val model: String?,
    val firmware: String?,
    val serial: String?,
    val address: String,
    /** True when the connected device speaks the vivo GAIA protocol (has the RFCOMM UUID). */
    val supported: Boolean,
)

@Composable
internal fun MoreEarphoneFeaturesPage(
    contentPadding: PaddingValues,
    capability: CalibrationCapability,
    onOpenFitTest: () -> Unit,
    onOpenHearing: () -> Unit,
    onOpenAudio: (() -> Unit)?,
    deviceInfo: VivoDeviceInfo? = null,
    onRefreshDeviceInfo: () -> Unit = {},
) {
    // The buds never push firmware/model/serial, and the connect-time answer is not cached
    // across processes, so opening the page re-runs the query chain.
    LaunchedEffect(deviceInfo?.address) {
        if (deviceInfo?.supported == true) onRefreshDeviceInfo()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
    ) {
        if (deviceInfo != null && deviceInfo.supported) {
            SmallTitle(text = stringResource(R.string.device_info_title))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                DeviceInfoRow(R.string.device_info_model, deviceInfo.model)
                DeviceInfoRow(R.string.device_info_firmware, deviceInfo.firmware)
                DeviceInfoRow(R.string.device_info_serial, deviceInfo.serial)
                DeviceInfoRow(R.string.device_info_mac, deviceInfo.address.uppercase())
            }
        }
        if (capability.canCalibrate) {
            SmallTitle(text = stringResource(R.string.earphone_hearing_tools))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                if (capability.fitDetection) {
                    EarphoneFeatureLink(R.string.fit_detection_title, R.string.fit_detection_summary, onOpen = onOpenFitTest)
                }
                if (capability.hearingEnhancement) {
                    EarphoneFeatureLink(R.string.hearing_title, R.string.hearing_summary, onOpen = onOpenHearing)
                }
            }
        }
        if (onOpenAudio != null) {
            SmallTitle(text = stringResource(R.string.earphone_audio_parameters))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                EarphoneFeatureLink(R.string.a2dp_settings_title, R.string.a2dp_settings_summary, onOpen = onOpenAudio)
            }
        }
    }
}

@Composable
private fun DeviceInfoRow(titleRes: Int, value: String?) {
    BasicComponent(
        title = stringResource(titleRes),
        summary = value?.takeIf { it.isNotBlank() } ?: stringResource(R.string.device_info_unknown),
    )
}
