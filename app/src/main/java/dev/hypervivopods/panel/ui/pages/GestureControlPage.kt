package dev.hypervivopods.panel.ui.pages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.artwork.EarphonePref
import dev.hypervivopods.panel.artwork.ui.GestureEarbudPreview
import dev.hypervivopods.panel.pods.GestureAssignment
import dev.hypervivopods.panel.pods.GestureCapability
import dev.hypervivopods.panel.pods.GestureNoiseMode
import dev.hypervivopods.panel.pods.GestureProtocol
import dev.hypervivopods.panel.pods.GestureRow
import dev.hypervivopods.panel.ui.components.EarphoneFeatureLink
import dev.hypervivopods.panel.pods.functionFor
import dev.hypervivopods.panel.pods.reportedFunctionFor
import dev.hypervivopods.panel.ui.components.AppearanceCard
import dev.hypervivopods.panel.ui.components.AppearanceDropdown
import dev.hypervivopods.panel.ui.components.AppearanceMultiDropdown
import dev.hypervivopods.panel.ui.components.AppearanceTabs
import dev.hypervivopods.panel.utils.miuiStrongToast.data.HyperVivoPodsAction
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference

private sealed interface GestureChange {
    data class Function(val row: GestureRow, val side: Int, val value: Int) : GestureChange
    data class Cycle(val type: Int, val mask: Int) : GestureChange
}

@Composable
internal fun GestureControlPage(
    address: String,
    connected: Boolean,
    capability: GestureCapability,
    earphone: EarphonePref?,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    var side by rememberSaveable(address) { mutableIntStateOf(1) }
    var leftPreviewAction by rememberSaveable(address) { mutableIntStateOf(0) }
    var rightPreviewAction by rememberSaveable(address) { mutableIntStateOf(0) }
    // Devices without a gesture-report frame (vivo/iQOO) keep the selection locally. An empty
    // (non-null) list marks them "ready" so the page never sits in a permanent loading state.
    val localOnly = !capability.reportSupported
    var assignments by remember(address, connected, capability) {
        mutableStateOf<List<GestureAssignment>?>(if (localOnly) emptyList() else null)
    }
    var cycles by remember(address, connected, capability) { mutableStateOf(emptyMap<Int, Int>()) }
    var pending by remember(address, connected, capability) { mutableStateOf<GestureChange?>(null) }
    // vivo call touch: two GLOBAL switches (0x0150 [0x03][mode]) rather than a per-ear dropdown.
    // The buds have no query for it, so the controller replays the last ACK on UI init; until
    // then `callKnown` is false and the switches show the factory default (both on).
    var callAnswer by remember(address, connected) { mutableStateOf(true) }
    var callReject by remember(address, connected) { mutableStateOf(true) }
    var callKnown by remember(address, connected) { mutableStateOf(false) }

    fun send(command: String, extras: Intent.() -> Unit = {}) {
        if (!connected) return
        context.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_GESTURE_COMMAND).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra("address", address)
            putExtra("command", command)
            extras()
        })
    }

    fun finish(confirmed: Boolean) {
        pending = null
        if (!confirmed) Toast.makeText(context, R.string.gesture_save_failed, Toast.LENGTH_SHORT).show()
    }

    fun setCallTouch(answer: Boolean, reject: Boolean) {
        callAnswer = answer
        callReject = reject
        if (!connected) return
        context.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_VIVO_CALL_TOUCH_SET).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra("address", address)
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_ANSWER, answer)
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_REJECT, reject)
        })
    }

    DisposableEffect(context, address, connected, capability) {
        if (!connected || capability.rows.isEmpty()) return@DisposableEffect onDispose {}
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (!address.equals(intent?.getStringExtra("address"), ignoreCase = true)) return
                if (intent?.action == HyperVivoPodsAction.ACTION_PODS_VIVO_CALL_TOUCH_CHANGED) {
                    callAnswer = intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_ANSWER, true)
                    callReject = intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_REJECT, true)
                    callKnown = intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_KNOWN, false)
                    return
                }
                if (intent?.action == HyperVivoPodsAction.ACTION_PODS_VIVO_TOUCH_CHANGED) {
                    // vivo/iQOO buds answer a touch SET with 0x8102 / 0x8131 / 0x8106. Mirroring
                    // that answer is what makes the page show the function the buds really stored
                    // instead of the local selection (double tap used to be silently rewritten).
                    val kind = intent.getIntExtra(HyperVivoPodsAction.EXTRA_VIVO_TOUCH_KIND, -1)
                    val left = intent.getIntExtra(HyperVivoPodsAction.EXTRA_VIVO_TOUCH_LEFT, 0)
                    val right = intent.getIntExtra(HyperVivoPodsAction.EXTRA_VIVO_TOUCH_RIGHT, 0)
                    val row = capability.rows.firstOrNull { !it.isCall && it.wireAction == kind } ?: return
                    // The controller already decoded the wire byte into a UI function id
                    // (double tap masks the right ear's bit4, long press/triple translate their
                    // own value domain), so the values are used as-is.
                    val leftUi = left
                    val rightUi = right
                    if (leftUi < 0 && rightUi < 0) return
                    if (leftUi >= 0 && row.functions.none { it == leftUi }) return
                    if (rightUi >= 0 && row.functions.none { it == rightUi }) return
                    // -1 = this ear was not part of the answer (0x8102 replies to a one-ear
                    // SET with a single value), so its previous selection is left alone.
                    val kept = assignments.orEmpty().filterNot {
                        it.action == row.wireAction && (
                            (leftUi >= 0 && it.side == 1) || (rightUi >= 0 && it.side == 2)
                            )
                    }
                    assignments = kept + buildList {
                        if (leftUi >= 0) add(GestureAssignment(1, row.button, row.wireAction, leftUi))
                        if (rightUi >= 0) add(GestureAssignment(2, row.button, row.wireAction, rightUi))
                    }
                    val change = pending as? GestureChange.Function
                    if (change != null && change.row.wireAction == kind &&
                        ((change.side == 1 && leftUi >= 0) || (change.side == 2 && rightUi >= 0))
                    ) {
                        finish(confirmed = true)
                    }
                    return
                }
                val packet = intent?.getByteArrayExtra("packet") ?: return
                when (val report = GestureProtocol.parse(packet)) {
                    is GestureProtocol.Report.Functions -> {
                        assignments = report.assignments
                        val change = pending as? GestureChange.Function
                        if (change != null &&
                            report.assignments.reportedFunctionFor(change.row, change.side) == change.value
                        ) {
                            finish(confirmed = true)
                        }
                    }
                    is GestureProtocol.Report.Cycle -> {
                        cycles = cycles + (report.type to report.mask)
                        val change = pending as? GestureChange.Cycle
                        if (change != null && change.type == report.type && change.mask == report.mask) {
                            finish(confirmed = true)
                        }
                    }
                    null -> Unit
                }
            }
        }
        context.registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(HyperVivoPodsAction.ACTION_PODS_GESTURE_REPORT)
                addAction(HyperVivoPodsAction.ACTION_PODS_VIVO_TOUCH_CHANGED)
                addAction(HyperVivoPodsAction.ACTION_PODS_VIVO_CALL_TOUCH_CHANGED)
            },
            Context.RECEIVER_EXPORTED,
        )
        send("query")
        onDispose { context.unregisterReceiver(receiver) }
    }

    LaunchedEffect(pending) {
        if (pending != null) {
            delay(1_250)
            send("query")
            delay(2_000)
            finish(confirmed = false)
        }
    }

    var loadingTimedOut by remember(address, connected, capability) { mutableStateOf(false) }
    var loadAttempt by remember(address, connected, capability) { mutableIntStateOf(0) }
    val ready = (assignments != null || capability.rows.none { it.functions.isNotEmpty() }) &&
        (capability.noiseModes.isEmpty() || cycles.containsKey(capability.cycleType(side)))
    LaunchedEffect(connected, ready, loadAttempt) {
        loadingTimedOut = false
        if (connected && !ready) {
            if (loadAttempt > 0) send("query")
            delay(3_250)
            loadingTimedOut = true
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppearanceTabs(
            tabs = listOf(stringResource(R.string.gesture_left), stringResource(R.string.gesture_right)),
            selectedIndex = side - 1,
            onSelect = { side = it + 1 },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            inTopBar = false,
            enabled = connected,
        )
        AnimatedContent(
            targetState = side,
            modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
            transitionSpec = {
                val direction = if (targetState > initialState) SlideDirection.Left else SlideDirection.Right
                val enter = slideIntoContainer(direction, tween(280)) { it / 3 } + fadeIn(tween(200))
                val exit = slideOutOfContainer(direction, tween(280)) { it / 3 } + fadeOut(tween(180))
                enter togetherWith exit
            },
            label = "Earbud gesture settings",
        ) { tabSide ->
            val active = tabSide == side
            val editable = connected && active
            val previewAction = if (tabSide == 1) leftPreviewAction else rightPreviewAction
            val previewRow = if (previewAction == 0) {
                capability.rows.firstOrNull { !it.isCall && it.wireAction == 1 }
            } else {
                capability.rows.firstOrNull { it.action == previewAction }
            }
            fun showPreview(row: GestureRow) {
                if (!editable) return
                if (tabSide == 1) leftPreviewAction = row.action else rightPreviewAction = row.action
            }
            Column(Modifier.fillMaxSize()) {
                GestureEarbudPreview(
                    earphone = earphone,
                    side = tabSide,
                    action = (previewRow?.action ?: 1).takeIf { connected },
                    wireAction = (previewRow?.wireAction ?: 16).takeIf { connected },
                    playing = editable,
                    description = stringResource(if (tabSide == 1) R.string.gesture_left else R.string.gesture_right),
                )
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!connected) item {
                        Text(
                            text = stringResource(R.string.calibration_connection_required),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    if (connected && loadingTimedOut) item {
                        AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                            EarphoneFeatureLink(
                                title = R.string.gesture_retry,
                                enabled = active,
                                onOpen = { loadAttempt++ },
                            )
                        }
                    }
                    for (isCall in listOf(false, true)) {
                        val rows = capability.rows.filter { it.isCall == isCall }
                        if (rows.isEmpty()) continue
                        item {
                            if (isCall) Text(
                                text = stringResource(R.string.gesture_calls),
                                modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                            )
                            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                                for (row in rows) {
                                    val title = stringResource(row.label())
                                    val current = assignments?.functionFor(row, tabSide)
                                    if (row.functions.isNotEmpty()) key(editable) {
                                        AppearanceDropdown(
                                            title = title,
                                            items = row.functions.map { stringResource(functionLabel(it)) },
                                            selectedIndex = row.functions.indexOf(current),
                                        enabled = editable && assignments != null && pending == null,
                                        onExpandedChange = { if (it) showPreview(row) },
                                        onSelectedIndexChange = { index ->
                                            val function = row.functions[index]
                                            if (editable && pending == null && current != function) {
                                                if (localOnly) {
                                                    // No report frame: track the selection locally and
                                                    // confirm immediately after sending the command.
                                                    assignments = (assignments.orEmpty()).filterNot {
                                                        it.side == tabSide && it.button == row.button && it.action == row.wireAction
                                                    } + GestureAssignment(tabSide, row.button, row.wireAction, function)
                                                    send("function") {
                                                        putExtra("side", tabSide)
                                                        putExtra("action", row.action)
                                                        putExtra("call", row.isCall)
                                                        putExtra("function", function)
                                                    }
                                                    finish(confirmed = true)
                                                } else {
                                                    pending = GestureChange.Function(row, tabSide, function)
                                                    send("function") {
                                                        putExtra("side", tabSide)
                                                        putExtra("action", row.action)
                                                        putExtra("call", row.isCall)
                                                        putExtra("function", function)
                                                    }
                                                }
                                            }
                                        },
                                        )
                                    }
                                    if (row.editsNoiseCycle &&
                                        (current == 8 || row.functions.isEmpty() || assignments == null)
                                    ) {
                                        val type = capability.cycleType(tabSide)
                                        val pendingCycle = (pending as? GestureChange.Cycle)?.takeIf { it.type == type }
                                        GestureCycleDropdown(
                                            title = if (row.functions.isEmpty()) title else stringResource(R.string.gesture_cycle),
                                            modes = capability.noiseModes,
                                            mask = pendingCycle?.mask ?: cycles[type],
                                            enabled = editable && (row.functions.isEmpty() || current == 8),
                                            canChange = pending == null,
                                            onOpen = { showPreview(row) },
                                            onChange = { mask ->
                                                if (editable && pending == null && capability.supportsCycle(mask)) {
                                                    pending = GestureChange.Cycle(type, mask)
                                                    send("cycle") {
                                                        putExtra("side", tabSide)
                                                        putExtra("mask", mask)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // vivo call touch replaces the old single "call" dropdown: the buds take one
                    // global mode byte with two independent bits, so the official page shows two
                    // switches ("按一下接听/挂断" and "长按拒接") and so do we.
                    if (capability.callTouch) item {
                        Text(
                            text = stringResource(R.string.gesture_calls),
                            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                        )
                        AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                            val unknown = stringResource(R.string.gesture_call_unknown)
                            SwitchPreference(
                                title = stringResource(R.string.gesture_call_answer),
                                summary = if (callKnown) {
                                    stringResource(R.string.gesture_call_answer_summary)
                                } else {
                                    unknown
                                },
                                enabled = editable,
                                checked = callAnswer,
                                onCheckedChange = { setCallTouch(it, callReject) },
                            )
                            SwitchPreference(
                                title = stringResource(R.string.gesture_call_reject),
                                summary = if (callKnown) {
                                    stringResource(R.string.gesture_call_reject_summary)
                                } else {
                                    unknown
                                },
                                enabled = editable,
                                checked = callReject,
                                onCheckedChange = { setCallTouch(callAnswer, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GestureCycleDropdown(
    title: String,
    modes: List<GestureNoiseMode>,
    mask: Int?,
    enabled: Boolean,
    canChange: Boolean,
    onOpen: () -> Unit,
    onChange: (Int) -> Unit,
) {
    val allowed = modes.fold(0) { result, mode -> result or mode.bit }
    val selected = (mask ?: 0) and allowed
    val names = modes.map { stringResource(noiseModeLabel(it.modeType)) }
    AppearanceMultiDropdown(
        title = title,
        summary = names.filterIndexed { i, _ -> selected and modes[i].bit != 0 }
            .joinToString(stringResource(R.string.gesture_mode_separator))
            .ifEmpty { stringResource(R.string.gesture_cycle_hint) },
        enabled = enabled && mask != null,
        onOpen = onOpen,
        items = modes.mapIndexed { i, mode ->
            val next = selected xor mode.bit
            DropdownItem(
                text = names[i],
                selected = selected and mode.bit != 0,
                onClick = if (canChange && next.countOneBits() in 1..3) {
                    { onChange(next) }
                } else null,
            )
        },
    )
}

private fun GestureRow.label(): Int = when (action) {
    1 -> if (isCall) R.string.gesture_button_press else R.string.gesture_tap
    // vivo call touch reuses action=2 (with isCall=true) as its row identity, but on the buds it
    // is a single press ("press once to answer/end"), not a double tap. OPPO's call row (29)
    // stays a double tap.
    2 -> if (isCall) R.string.gesture_button_press else R.string.gesture_double_tap
    29 -> R.string.gesture_double_tap
    3, 30 -> R.string.gesture_triple_tap
    4 -> if (isCall) R.string.gesture_button_hold else R.string.gesture_touch_hold
    5 -> R.string.gesture_slide
    6, 31 -> R.string.gesture_touch_long_hold
    11, 27 -> R.string.gesture_touch_hold
    16, 32 -> R.string.gesture_squeeze
    17, 33 -> R.string.gesture_double_squeeze
    18, 34 -> R.string.gesture_triple_squeeze
    19, 20 -> R.string.gesture_squeeze_hold
    22, 35 -> R.string.gesture_squeeze_long_hold
    25, 37 -> R.string.gesture_button_hold
    26 -> R.string.gesture_button_double
    28 -> R.string.gesture_tap
    36 -> R.string.gesture_button_press
    else -> R.string.gesture_title
}

private fun functionLabel(function: Int): Int = when (function) {
    1 -> R.string.gesture_play_pause
    3 -> R.string.gesture_voice_assistant
    5 -> R.string.gesture_previous
    6 -> R.string.gesture_next
    7 -> R.string.gesture_volume
    8 -> R.string.gesture_noise_control
    10 -> R.string.gesture_switch_track
    11 -> R.string.gesture_volume_up
    12 -> R.string.gesture_volume_down
    13 -> R.string.gesture_switch_devices
    17 -> R.string.game_mode
    18 -> R.string.gesture_zen
    22 -> R.string.gesture_favorite
    // vivo touch-operation ids (official arrays): 26 translate mode, 40..43 the four
    // noise-control combinations a long press can run.
    26 -> R.string.gesture_translate_mode
    40 -> R.string.gesture_noise_toggle
    41 -> R.string.gesture_transparency_toggle
    42 -> R.string.gesture_noise_transparency
    43 -> R.string.gesture_cycle
    28 -> R.string.gesture_decline
    29 -> R.string.gesture_answer
    else -> R.string.gesture_none
}

private fun noiseModeLabel(mode: Int): Int = when (mode) {
    2 -> R.string.transparency_title
    3 -> R.string.gesture_weak_nc
    4 -> R.string.gesture_strong_nc
    5 -> R.string.gesture_nc
    6 -> R.string.gesture_voice
    7 -> R.string.gesture_smart_nc
    10 -> R.string.adaptive_title
    else -> R.string.off
}
