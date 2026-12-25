package app.remosa.ui.screens.remote

import androidx.annotation.StringRes
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.remosa.R
import app.remosa.core.host.HostProfile
import app.remosa.core.host.ShortcutId
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.components.SectionHeader
import app.remosa.ui.components.SwitchRow
import app.remosa.ui.components.raised
import app.remosa.ui.theme.Haptics
import app.remosa.ui.theme.Spacing

private val TileHeight = 54.dp

/** Something to do at a tap: what it is called, and the keys it stands for if it stands for any. */
private class Command(val icon: ImageVector, val label: String, val hint: String?, val run: () -> Unit)

/** What the PC does at one tap: share the clipboard, press a shortcut, change its volume, open something, or go to sleep. */
@Composable
fun CommandsTab(
    state: RemoteUiState,
    actions: RemoteActions,
    keyboard: KeyboardSession,
    haptics: Haptics,
    modifier: Modifier = Modifier,
) {
    var choosing by remember { mutableStateOf(false) }

    val clipboard = listOf(
        Command(Icons.Rounded.ContentPaste, stringResource(R.string.keys_paste_phone), null, actions::pasteFromPhone),
        Command(Icons.Rounded.ContentCopy, stringResource(R.string.keys_copy_pc), null, actions::copyFromPc),
    )
    // In the order of the full list, however they were chosen.
    val shortcuts = ShortcutId.values().filter { it in state.preferences.shortcuts }.map { id ->
        val chord = HostProfile.chord(id)
        Command(iconFor(id), labelFor(id), HostProfile.describe(chord)) { keyboard.shortcut(chord) }
    }
    val pc = systemActions(state).map { Command(it.icon, stringResource(it.label), null) { actions.send(it.event) } }

    fun volume(direction: InputEvent.VolumeDirection) {
        haptics.key()
        actions.send(InputEvent.VolumeCommand(direction))
    }

    var question by remember { mutableStateOf<PowerQuestion?>(null) }
    fun launch(action: InputEvent.SystemAction) = actions.send(InputEvent.LaunchAction(action))
    val power = listOf(
        Command(Icons.Rounded.Bedtime, stringResource(R.string.power_sleep), null) { launch(InputEvent.SystemAction.SLEEP) },
        Command(Icons.Rounded.AcUnit, stringResource(R.string.power_hibernate), null) {
            if (state.hostInfo.capabilities.hibernate) launch(InputEvent.SystemAction.HIBERNATE) else question = PowerQuestion.HIBERNATION_OFF
        },
        Command(Icons.Rounded.RestartAlt, stringResource(R.string.power_restart), null) { question = PowerQuestion.RESTART },
        Command(Icons.Rounded.PowerSettingsNew, stringResource(R.string.power_shut_down), null) { question = PowerQuestion.SHUT_DOWN },
    )

    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = when {
            maxWidth > 600.dp -> 4
            // Large letters need the whole width.
            LocalDensity.current.fontScale >= 1.3f -> 1
            else -> 2
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            state.pcClipboard?.let { text ->
                PcClipboardCard(text, onCopy = actions::copyPcClipboardToPhone, onDismiss = actions::dismissPcClipboard)
            }
            if (state.clipboardAvailable) {
                SectionHeader(stringResource(R.string.commands_clipboard), horizontalPadding = 0.dp)
                Tiles(clipboard, columns, haptics)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(stringResource(R.string.keys_section_shortcuts), Modifier.weight(1f), horizontalPadding = 0.dp)
                TextButton(onClick = { choosing = true }) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.padding(end = Spacing.sm).size(18.dp))
                    Text(stringResource(R.string.keys_choose_shortcuts))
                }
            }
            Tiles(shortcuts, columns, haptics)
            SectionHeader(stringResource(R.string.commands_volume), horizontalPadding = 0.dp)
            VolumeKeys(
                onQuieter = { volume(InputEvent.VolumeDirection.DOWN) },
                onMute = { volume(InputEvent.VolumeDirection.MUTE) },
                onLouder = { volume(InputEvent.VolumeDirection.UP) },
            )
            SectionHeader(stringResource(R.string.media_system), horizontalPadding = 0.dp)
            Tiles(pc, columns, haptics)
            if (state.powerAvailable) {
                SectionHeader(stringResource(R.string.power_section), horizontalPadding = 0.dp)
                Tiles(power, columns, haptics)
            }
        }
    }

    question?.let { asked ->
        PowerDialog(
            asked,
            pc = (state.connection as? ConnectionState.Connected)?.deviceName.orEmpty(),
            onYes = { asked.action?.let(::launch) },
            onDismiss = { question = null },
        )
    }
    if (choosing) ShortcutsSheet(state.preferences.shortcuts, actions::showShortcut, onDismiss = { choosing = false })
}

@Composable
private fun Tiles(commands: List<Command>, columns: Int, haptics: Haptics) {
    for (row in commands.chunked(columns)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            for (command in row) Tile(command, haptics, Modifier.weight(1f))
            // A last one without a neighbour is as wide as the others.
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Tile(command: Command, haptics: Haptics, modifier: Modifier = Modifier) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    Surface(
        onClick = {
            haptics.key()
            command.run()
        },
        interactionSource = presses,
        shape = MaterialTheme.shapes.medium,
        color = Color.Transparent,
        modifier = modifier.heightIn(min = TileHeight).raised(MaterialTheme.colorScheme.surfaceContainerHigh, pressed = pressed),
    ) {
        Row(
            Modifier.heightIn(min = TileHeight).padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Icon(command.icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(command.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (command.hint != null) {
                Text(command.hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ── The PC itself ────────────────────────────────────────────────────

private class SystemActionItem(val icon: ImageVector, val event: InputEvent, @StringRes val label: Int)

/**
 * The actions this connection can perform. Over Wi-Fi the server does all of them; over
 * Bluetooth only those that Windows has a keyboard shortcut for can be sent.
 */
private fun systemActions(state: RemoteUiState): List<SystemActionItem> = buildList {
    fun offer(icon: ImageVector, action: InputEvent.SystemAction, @StringRes label: Int) {
        if (state.overWifi || HostProfile.systemChord(action) != null) {
            add(SystemActionItem(icon, InputEvent.LaunchAction(action), label))
        }
    }
    offer(Icons.Rounded.DesktopWindows, InputEvent.SystemAction.SHOW_DESKTOP, R.string.action_show_desktop)
    offer(Icons.Rounded.Dashboard, InputEvent.SystemAction.TASK_VIEW, R.string.action_task_view)
    offer(Icons.Rounded.Speed, InputEvent.SystemAction.TASK_MANAGER, R.string.action_task_manager)
    offer(Icons.Rounded.Screenshot, InputEvent.SystemAction.SCREENSHOT, R.string.action_screenshot)
    offer(Icons.Rounded.Folder, InputEvent.SystemAction.FILE_MANAGER, R.string.action_file_manager)
    offer(Icons.Rounded.Public, InputEvent.SystemAction.BROWSER, R.string.action_browser)
    add(SystemActionItem(Icons.Rounded.Lock, InputEvent.LockScreen, R.string.action_lock))
}

// ── Power ────────────────────────────────────────────────────────────

/** What is asked, or said, before the PC is switched off. */
private enum class PowerQuestion(val action: InputEvent.SystemAction?, @StringRes val title: Int, @StringRes val body: Int, @StringRes val yes: Int) {
    RESTART(InputEvent.SystemAction.RESTART, R.string.power_restart_title, R.string.power_unsaved, R.string.power_restart),
    SHUT_DOWN(InputEvent.SystemAction.SHUT_DOWN, R.string.power_shut_down_title, R.string.power_unsaved, R.string.power_shut_down),
    HIBERNATION_OFF(null, R.string.power_hibernate_off_title, R.string.power_hibernate_off_body, R.string.action_close),
}

@Composable
private fun PowerDialog(question: PowerQuestion, pc: String, onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(question.title, pc)) },
        text = { Text(stringResource(question.body)) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onYes() }) { Text(stringResource(question.yes)) }
        },
        dismissButton = {
            if (question.action != null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

// ── Shortcuts and clipboard ──────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortcutsSheet(shown: Set<ShortcutId>, onShow: (ShortcutId, Boolean) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ShortcutChoices(shown, onShow)
    }
}

/** Every shortcut there is, with a switch for whether the page shows it. */
@Composable
internal fun ShortcutChoices(shown: Set<ShortcutId>, onShow: (ShortcutId, Boolean) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.xl)) {
        Text(
            stringResource(R.string.keys_choose_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(horizontal = Spacing.screen).padding(bottom = Spacing.sm),
        )
        for (id in ShortcutId.values()) {
            SwitchRow(
                title = labelFor(id),
                subtitle = HostProfile.describe(HostProfile.chord(id)),
                checked = id in shown,
                onCheckedChange = { onShow(id, it) },
            )
        }
    }
}

@Composable
private fun PcClipboardCard(text: String, onCopy: () -> Unit, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(
                stringResource(R.string.keys_pc_clipboard),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.keys_dismiss)) }
                TextButton(onClick = onCopy) { Text(stringResource(R.string.keys_pc_clipboard_copy)) }
            }
        }
    }
}

private fun iconFor(id: ShortcutId): ImageVector = when (id) {
    ShortcutId.COPY -> Icons.Rounded.ContentCopy
    ShortcutId.PASTE -> Icons.Rounded.ContentPaste
    ShortcutId.CUT -> Icons.Rounded.ContentCut
    ShortcutId.UNDO -> Icons.Rounded.Undo
    ShortcutId.REDO -> Icons.Rounded.Redo
    ShortcutId.SELECT_ALL -> Icons.Rounded.SelectAll
    ShortcutId.FIND -> Icons.Rounded.Search
    ShortcutId.SAVE -> Icons.Rounded.Save
    ShortcutId.NEW_TAB -> Icons.Rounded.Tab
    ShortcutId.CLOSE_TAB -> Icons.Rounded.Close
    ShortcutId.REFRESH -> Icons.Rounded.Refresh
    ShortcutId.SWITCH_APP -> Icons.Rounded.SwapHoriz
}

@Composable
private fun labelFor(id: ShortcutId): String = stringResource(
    when (id) {
        ShortcutId.COPY -> R.string.shortcut_copy
        ShortcutId.PASTE -> R.string.shortcut_paste
        ShortcutId.CUT -> R.string.shortcut_cut
        ShortcutId.UNDO -> R.string.shortcut_undo
        ShortcutId.REDO -> R.string.shortcut_redo
        ShortcutId.SELECT_ALL -> R.string.shortcut_select_all
        ShortcutId.FIND -> R.string.shortcut_find
        ShortcutId.SAVE -> R.string.shortcut_save
        ShortcutId.NEW_TAB -> R.string.shortcut_new_tab
        ShortcutId.CLOSE_TAB -> R.string.shortcut_close_tab
        ShortcutId.REFRESH -> R.string.shortcut_refresh
        ShortcutId.SWITCH_APP -> R.string.shortcut_switch_app
    },
)
