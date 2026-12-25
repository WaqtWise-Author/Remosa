package app.remosa.ui.screens.remote

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.remosa.R
import app.remosa.core.host.HostProfile
import app.remosa.core.input.HidKeyCodes
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.components.SectionHeader
import app.remosa.ui.components.raised
import app.remosa.ui.theme.Haptics
import app.remosa.ui.theme.RemosaTheme
import app.remosa.ui.theme.Spacing
import kotlinx.coroutines.delay

/**
 * The buttons for watching a film, laid out for MPC-HC (the player in the K-Lite codec pack) and right
 * for most others: play and the tracks, skipping, volume, full screen, and closing the player.
 */
@Composable
fun MediaTab(
    state: RemoteUiState,
    actions: RemoteActions,
    keyboard: KeyboardSession,
    haptics: Haptics,
    modifier: Modifier = Modifier,
) {
    // The play button shows what a press would do, which the PC is asked only while this page is on screen.
    DisposableEffect(Unit) {
        actions.mediaVisible(true)
        onDispose { actions.mediaVisible(false) }
    }

    val send = { event: InputEvent -> haptics.key(); actions.send(event) }
    val tap = { usage: Int ->
        haptics.key()
        actions.send(InputEvent.KeyPress(usage))
        actions.send(InputEvent.KeyRelease(usage))
    }

    val playing: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundKey(Icons.Rounded.SkipPrevious, R.string.media_previous, 80.dp) { send(InputEvent.MediaCommand(InputEvent.MediaAction.PREV)) }
            RoundKey(
                if (state.nowPlaying.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                R.string.media_play_pause,
                112.dp,
                face = RemosaTheme.extended.signal,
                ink = RemosaTheme.extended.onSignal,
            ) { send(InputEvent.MediaCommand(InputEvent.MediaAction.PLAY_PAUSE)) }
            RoundKey(Icons.Rounded.SkipNext, R.string.media_next, 80.dp) { send(InputEvent.MediaCommand(InputEvent.MediaAction.NEXT)) }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val rewind = stringResource(R.string.media_rewind)
            val forward = stringResource(R.string.media_forward)
            RepeatButton(Icons.Rounded.FastRewind, rewind, rewind, { tap(HidKeyCodes.LEFT) }, Modifier.weight(1f), repeatMs = SKIP_REPEAT_MS)
            RepeatButton(Icons.Rounded.FastForward, forward, forward, { tap(HidKeyCodes.RIGHT) }, Modifier.weight(1f), repeatMs = SKIP_REPEAT_MS)
        }
    }
    val rest: @Composable () -> Unit = {
        // The player's own volume. That of the whole PC is on the Commands page.
        Section(stringResource(R.string.media_volume)) {
            VolumeKeys(
                onQuieter = { tap(HidKeyCodes.DOWN) },
                onMute = {
                    haptics.key()
                    keyboard.shortcut(HostProfile.playerMuteChord)
                },
                onLouder = { tap(HidKeyCodes.UP) },
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            WideKey(Icons.Rounded.Fullscreen, R.string.media_full_screen, Modifier.weight(1f)) {
                haptics.key()
                keyboard.shortcut(HostProfile.fullScreenChord)
            }
            if (state.canCloseWindow) {
                WideKey(
                    Icons.Rounded.Close, R.string.media_close_window, Modifier.weight(1f),
                    face = MaterialTheme.colorScheme.errorContainer,
                    ink = MaterialTheme.colorScheme.onErrorContainer,
                ) { send(InputEvent.LaunchAction(InputEvent.SystemAction.CLOSE_WINDOW)) }
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val sideways = maxWidth > maxHeight
        // In the middle of the page, where a thumb is; when they do not fit they scroll.
        val group: @Composable (Modifier, @Composable () -> Unit) -> Unit = { place, buttons ->
            Column(place, verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically)) { buttons() }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight),
            contentAlignment = Alignment.Center,
        ) {
            if (sideways) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xl), verticalAlignment = Alignment.CenterVertically) {
                    group(Modifier.weight(1f), playing)
                    group(Modifier.weight(1f), rest)
                }
            } else {
                group(Modifier.fillMaxWidth()) {
                    playing()
                    rest()
                }
            }
        }
    }
}

/** Quieter, mute and louder. The outer two go on for as long as they are held. */
@Composable
internal fun VolumeKeys(onQuieter: () -> Unit, onMute: () -> Unit, onLouder: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        RepeatButton(
            icon = Icons.AutoMirrored.Rounded.VolumeDown,
            label = stringResource(R.string.media_quieter),
            description = stringResource(R.string.media_volume_down),
            onFire = onQuieter,
            modifier = Modifier.weight(1f),
        )
        RepeatButton(
            icon = Icons.AutoMirrored.Rounded.VolumeOff,
            label = stringResource(R.string.media_mute),
            description = stringResource(R.string.media_mute),
            onFire = onMute,
            repeat = false,
            modifier = Modifier.weight(1f),
        )
        RepeatButton(
            icon = Icons.AutoMirrored.Rounded.VolumeUp,
            label = stringResource(R.string.media_louder),
            description = stringResource(R.string.media_volume_up),
            onFire = onLouder,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        SectionHeader(title, horizontalPadding = 0.dp)
        content()
    }
}

@Composable
private fun RoundKey(
    icon: ImageVector,
    @StringRes description: Int,
    size: Dp,
    face: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ink: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    Surface(
        onClick = onClick,
        interactionSource = presses,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = ink,
        modifier = Modifier.size(size).raised(face, corner = size / 2, pressed = pressed).semantics { role = Role.Button },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, stringResource(description), Modifier.size(size / 2)) }
    }
}

@Composable
private fun WideKey(
    icon: ImageVector,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    face: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ink: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    Surface(
        onClick = onClick,
        interactionSource = presses,
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        contentColor = ink,
        modifier = modifier.height(64.dp).raised(face, corner = 18.dp, pressed = pressed).semantics { role = Role.Button },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp))
            Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** A button that fires once when pressed and, if held, keeps firing: volume goes up as long as you hold it. */
@Composable
private fun RepeatButton(
    icon: ImageVector,
    label: String,
    description: String,
    onFire: () -> Unit,
    modifier: Modifier = Modifier,
    repeat: Boolean = true,
    repeatMs: Long = VOLUME_REPEAT_MS,
) {
    val fire by rememberUpdatedState(onFire)
    var pressed by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .height(72.dp)
            .raised(
                if (pressed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                corner = 18.dp,
                pressed = pressed,
            )
            .pointerInput(repeat) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        fire()
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                        }
                    },
                )
            }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { fire(); true }
            },
        shape = MaterialTheme.shapes.large,
        color = Color.Transparent,
        contentColor = if (pressed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }

    if (repeat && pressed) {
        LaunchedEffect(Unit) {
            delay(HOLD_BEFORE_REPEAT_MS)
            while (true) {
                fire()
                delay(repeatMs)
            }
        }
    }
}

private const val HOLD_BEFORE_REPEAT_MS = 400L
private const val VOLUME_REPEAT_MS = 110L

/** A skip is five seconds of film, so holding the button must leave time to see where it is. */
private const val SKIP_REPEAT_MS = 250L
