package app.remosa.ui.screens.remote

import app.remosa.ui.components.WakeHelp
import app.remosa.core.trust.DeviceEntry
import app.remosa.connection.WakeState
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remosa.R
import app.remosa.connection.Notice
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.components.PrimaryButton
import app.remosa.ui.components.HeroIllustration
import app.remosa.ui.components.Scene
import app.remosa.ui.components.StatusDot
import app.remosa.ui.components.failureBody
import app.remosa.ui.components.failureTitle
import app.remosa.ui.components.raised
import app.remosa.ui.screens.files.FilesPageRoute
import app.remosa.ui.screens.files.openedText
import app.remosa.ui.screens.screen.ScreenPageRoute
import app.remosa.ui.theme.Haptics
import app.remosa.ui.theme.Spacing
import app.remosa.ui.theme.RemosaTheme
import app.remosa.ui.theme.rememberHaptics

/** From this width on there is room for the PC's name. */
private val RoomyWidth = 600.dp

/** What the chip and the gap beside it take from the row it shares with the page bar. */
private val ChipRoom = 64.dp

enum class RemoteMode(val icon: ImageVector, val label: Int) {
    PAD(Icons.Rounded.Mouse, R.string.remote_mode_pad),
    KEYS(Icons.Rounded.Keyboard, R.string.remote_mode_keys),
    COMMANDS(Icons.Rounded.Bolt, R.string.remote_mode_commands),
    MEDIA(Icons.Rounded.PlayCircle, R.string.remote_mode_media),
    FILES(Icons.Rounded.Folder, R.string.remote_mode_files),
    SCREEN(Icons.Rounded.DesktopWindows, R.string.remote_screen),
}

/** The pages this connection can fill. What a PC (or Bluetooth) cannot do has no page. */
private fun pagesOf(state: RemoteUiState): List<RemoteMode> = RemoteMode.values().filter { page ->
    when (page) {
        RemoteMode.FILES -> state.filesAvailable
        RemoteMode.SCREEN -> state.screenAvailable
        else -> true
    }
}

/** The remote control wired to its view model, with the brief messages it shows. */
@Composable
fun RemoteRoute(
    viewModel: RemoteViewModel,
    onGoToDevices: () -> Unit,
    onOpenScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    val sent = stringResource(R.string.notice_clipboard_sent)
    val empty = stringResource(R.string.notice_clipboard_empty)
    val disabled = stringResource(R.string.notice_clipboard_disabled)
    val fromPc = stringResource(R.string.notice_clipboard_from_pc)
    val resources = androidx.compose.ui.platform.LocalContext.current.resources

    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            val text = when (notice) {
                Notice.ClipboardSent -> sent
                Notice.ClipboardEmpty -> empty
                Notice.ClipboardDisabled -> disabled
                Notice.ClipboardFromPc -> fromPc
                is Notice.UntypeableText -> resources.getQuantityString(R.plurals.notice_untypeable, notice.count, notice.count)
            }
            snackbar.showSnackbar(text)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.openResults.collect { snackbar.showSnackbar(resources.getString(openedText(it.problem), it.name)) }
    }

    RemoteScreen(
        state = state,
        actions = viewModel,
        keyboard = viewModel.keyboard,
        snackbar = snackbar,
        onGoToDevices = onGoToDevices,
        screenPage = { haptics -> ScreenPageRoute(viewModel, haptics, onFullView = onOpenScreen) },
        filesPage = {
            val files by viewModel.files.collectAsStateWithLifecycle()
            FilesPageRoute(files, viewModel)
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    state: RemoteUiState,
    actions: RemoteActions,
    keyboard: KeyboardSession,
    onGoToDevices: () -> Unit,
    modifier: Modifier = Modifier,
    screenPage: @Composable (Haptics) -> Unit = {},
    filesPage: @Composable () -> Unit = {},
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var chosen by rememberSaveable { mutableStateOf(RemoteMode.PAD) }
    val pages = pagesOf(state)
    // A page that the next PC does not have is not lost, only not shown.
    val mode = if (chosen in pages) chosen else RemoteMode.PAD
    var details by remember { mutableStateOf(false) }
    var gestures by remember { mutableStateOf(false) }
    val haptics = rememberHaptics(state.preferences.hapticFeedback)

    val usable = state.connection is ConnectionState.Connected || state.connection is ConnectionState.Reconnecting

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // Without a connection there is nothing to control: show why, and the way to fix it,
        // instead of the chrome of a remote that cannot be used.
        if (!usable) {
            Box(Modifier.padding(padding).fillMaxSize().statusBarsPadding()) {
                val wake = state.wake
                when {
                    wake != null -> Waking(wake, actions, onGoToDevices)
                    state.asleep != null -> Asleep(state.asleep, actions, onGoToDevices)
                    else -> NotConnected(state.connection, onGoToDevices)
                }
            }
            return@Scaffold
        }
        BoxWithConstraints(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            val landscape = maxWidth > maxHeight
            val roomy = maxWidth >= RoomyWidth
            val content: @Composable (Modifier) -> Unit = { contentModifier ->
                RemoteContent(
                    state = state,
                    actions = actions,
                    keyboard = keyboard,
                    mode = mode,
                    haptics = haptics,
                    screenPage = screenPage,
                    filesPage = filesPage,
                    modifier = contentModifier,
                )
            }

            if (landscape) {
                Row(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .width(96.dp)
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .padding(vertical = Spacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        ConnectionChip(state.connection, state.transport, compact = true, onClick = { details = true })
                        PageRail(pages, mode, onSelect = { chosen = it }, modifier = Modifier.weight(1f))
                    }
                    content(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(end = Spacing.screen, top = Spacing.md, bottom = Spacing.md),
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(horizontal = Spacing.screen),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    // One row, so that the page has the rest. The PC's name, its delay and the gestures are behind
                    // the chip. When the names of the pages would be cut there, they get a row of their own.
                    val shared = pageBarFits(pages, this@BoxWithConstraints.maxWidth - Spacing.screen * 2 - ChipRoom)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ConnectionChip(state.connection, state.transport, compact = shared && !roomy, onClick = { details = true })
                        if (shared) PageBar(pages, mode, onSelect = { chosen = it }, modifier = Modifier.weight(1f))
                    }
                    if (!shared) PageBar(pages, mode, onSelect = { chosen = it }, modifier = Modifier.fillMaxWidth())
                    content(Modifier.weight(1f).fillMaxWidth().padding(bottom = Spacing.md))
                }
            }
        }
    }

    if (details) {
        ConnectionDetailsSheet(
            state,
            onDisconnect = { details = false; actions.disconnect() },
            onSwitch = { details = false; onGoToDevices() },
            onGestures = { details = false; gestures = true },
            onDismiss = { details = false },
        )
    }
    if (gestures) GestureHelpSheet(onDismiss = { gestures = false })
}

@Composable
private fun RemoteContent(
    state: RemoteUiState,
    actions: RemoteActions,
    keyboard: KeyboardSession,
    mode: RemoteMode,
    haptics: Haptics,
    screenPage: @Composable (Haptics) -> Unit,
    filesPage: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        Column(Modifier.fillMaxSize()) {
            // The keyboard shows its modifiers itself. Anywhere else, one that is still on has to be
            // seen, and it takes its own room rather than covering a control.
            if (mode != RemoteMode.KEYS) {
                ModifierHud(keyboard, Modifier.align(Alignment.CenterHorizontally).padding(bottom = Spacing.sm))
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "remoteMode",
                ) { current ->
                    when (current) {
                        RemoteMode.PAD -> TouchpadTab(state, actions::send, haptics)
                        RemoteMode.KEYS -> KeyboardTab(state, keyboard, haptics)
                        RemoteMode.COMMANDS -> CommandsTab(state, actions, keyboard, haptics)
                        RemoteMode.MEDIA -> MediaTab(state, actions, keyboard, haptics)
                        RemoteMode.FILES -> filesPage()
                        RemoteMode.SCREEN -> screenPage(haptics)
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = state.connection is ConnectionState.Reconnecting,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.matchParentSize(),
        ) {
            ReconnectingOverlay()
        }
    }
}

/** Covers the controls while the link is rebuilt, and swallows touches so nothing is sent into the void. */
@Composable
private fun ReconnectingOverlay() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f), MaterialTheme.shapes.extraLarge)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            CircularProgressIndicator()
            Text(stringResource(R.string.remote_reconnecting), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    }
}

/** One message in the middle of the page, and what to do about it. */
@Composable
private fun Message(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg, Alignment.CenterVertically),
        content = content,
    )
}

@Composable
private fun MessageText(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
)

/** While the PC sleeps nothing here reaches it, so there is nothing here but the button that wakes it. */
@Composable
private fun Asleep(pc: DeviceEntry, actions: RemoteActions, onGoToDevices: () -> Unit) = Message {
    Icon(Icons.Rounded.Bedtime, contentDescription = null, modifier = Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.failure_asleep_title, pc.name), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    if (pc.wakeAddresses.isNotEmpty()) {
        MessageText(stringResource(R.string.failure_asleep_body))
        WakeButton(pc, actions)
    } else {
        MessageText(stringResource(R.string.failure_lost_body))
    }
    TextButton(onClick = onGoToDevices) { Text(stringResource(R.string.remote_go_to_devices)) }
}

@Composable
private fun Waking(wake: WakeState, actions: RemoteActions, onGoToDevices: () -> Unit) = Message {
    when (wake) {
        is WakeState.Waking -> {
            CircularProgressIndicator()
            Text(stringResource(R.string.remote_waking, wake.entry.name), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            MessageText(stringResource(R.string.remote_waking_body))
            OutlinedButton(onClick = actions::dismissWake) { Text(stringResource(R.string.devices_wake_stop)) }
        }
        is WakeState.NoAnswer -> {
            Text(stringResource(R.string.devices_wake_failed_title, wake.entry.name), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            WakeHelp()
            WakeButton(wake.entry, actions)
            TextButton(onClick = { actions.dismissWake(); onGoToDevices() }) { Text(stringResource(R.string.remote_go_to_devices)) }
        }
    }
}

@Composable
private fun WakeButton(pc: DeviceEntry, actions: RemoteActions) {
    PrimaryButton(
        onClick = { actions.wake(pc) },
        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        contentPadding = PaddingValues(20.dp),
    ) {
        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.padding(end = Spacing.sm))
        Text(stringResource(R.string.remote_wake, pc.name), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun NotConnected(connection: ConnectionState, onGoToDevices: () -> Unit) = Message {
    HeroIllustration(Scene.PHONE_AND_PC, Modifier.padding(horizontal = Spacing.xl))
    when (connection) {
        is ConnectionState.Failed -> {
            Text(failureTitle(connection.reason, connection.deviceName), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            MessageText(failureBody(connection.reason, connection.deviceName, connection.hint))
        }
        is ConnectionState.Connecting -> {
            CircularProgressIndicator()
            Text(stringResource(R.string.devices_connecting_to, connection.deviceName), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
        else -> {
            Text(stringResource(R.string.remote_not_connected_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            MessageText(stringResource(R.string.remote_not_connected_body))
        }
    }
    PrimaryButton(onClick = onGoToDevices) { Text(stringResource(R.string.remote_go_to_devices)) }
}

// ── Chrome ───────────────────────────────────────────────────────────

/** Who the phone is connected to, always in view, and tappable for the details. */
@Composable
private fun ConnectionChip(
    connection: ConnectionState,
    transport: ConnectionState.Transport?,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = RemosaTheme.extended
    val (color, name, detail) = when (connection) {
        is ConnectionState.Connected -> Triple(
            if (connection.unstable) extended.warning else extended.success,
            connection.deviceName,
            connection.latencyMs?.let { stringResource(R.string.devices_latency, it) },
        )
        is ConnectionState.Reconnecting -> Triple(extended.warning, connection.deviceName, null)
        is ConnectionState.Connecting -> Triple(extended.warning, connection.deviceName, null)
        is ConnectionState.Failed -> Triple(MaterialTheme.colorScheme.error, connection.deviceName.orEmpty(), null)
        ConnectionState.Disconnected -> Triple(MaterialTheme.colorScheme.outline, stringResource(R.string.remote_not_connected_title), null)
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        modifier = modifier
            .raised(MaterialTheme.colorScheme.surfaceContainerHigh, corner = 18.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(color)
            if (!compact) {
                Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.widthIn(max = 220.dp), overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Icon(if (transport == ConnectionState.Transport.BLUETOOTH) Icons.Rounded.Bluetooth else Icons.Rounded.Wifi, contentDescription = name, modifier = Modifier.width(18.dp))
            }
        }
    }
}

// ── Sheets ───────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionDetailsSheet(
    state: RemoteUiState,
    onDisconnect: () -> Unit,
    onSwitch: () -> Unit,
    onGestures: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = Spacing.xl)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            val connection = state.connection
            val name = when (connection) {
                is ConnectionState.Connected -> connection.deviceName
                is ConnectionState.Reconnecting -> connection.deviceName
                is ConnectionState.Connecting -> connection.deviceName
                else -> stringResource(R.string.generic_your_pc)
            }
            Text(name, style = MaterialTheme.typography.headlineSmall)
            val via = when (state.transport) {
                ConnectionState.Transport.BLUETOOTH -> stringResource(R.string.devices_via_bluetooth)
                else -> stringResource(R.string.devices_via_wifi)
            }
            val latency = (connection as? ConnectionState.Connected)?.latencyMs?.let { stringResource(R.string.devices_latency, it) }
            Text(
                listOfNotNull(via, latency).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                OutlinedButton(onClick = onSwitch, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.remote_switch_device)) }
                PrimaryButton(onClick = onDisconnect, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.devices_disconnect)) }
            }
            TextButton(onClick = onGestures, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = null, modifier = Modifier.padding(end = Spacing.sm).size(18.dp))
                Text(stringResource(R.string.pad_gestures_title))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GestureHelpSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Spacing.xl)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(stringResource(R.string.pad_gestures_title), style = MaterialTheme.typography.headlineSmall)
            for (line in listOf(
                R.string.pad_gesture_move,
                R.string.pad_gesture_click,
                R.string.pad_gesture_drag,
                R.string.pad_gesture_scroll,
                R.string.pad_gesture_right,
                R.string.pad_gesture_middle,
                R.string.pad_gesture_buttons,
            )) {
                Text(stringResource(line), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
