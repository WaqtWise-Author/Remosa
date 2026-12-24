package app.remosa.ui.screens.screen

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remosa.R
import app.remosa.core.input.KeyboardSession
import app.remosa.core.screen.ScreenCursor
import app.remosa.core.screen.ScreenState
import app.remosa.core.screen.ScreenView
import app.remosa.ui.components.raised
import app.remosa.ui.screens.remote.RemoteUiState
import app.remosa.ui.screens.remote.RemoteViewModel
import app.remosa.ui.screens.remote.TouchpadTab
import app.remosa.ui.theme.Haptics
import app.remosa.ui.theme.Spacing

/** Until there is a picture, its place is shaped like most monitors. */
private const val USUAL_SHAPE = 16f / 9f

/** The screen page wired to the connection. The PC is only asked for its screen while this page is open. */
@Composable
fun ScreenPageRoute(viewModel: RemoteViewModel, haptics: Haptics, onFullView: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val view by viewModel.screen.collectAsStateWithLifecycle()
    val cursor by viewModel.screenCursor.collectAsStateWithLifecycle()

    LifecycleStartEffect(viewModel) {
        viewModel.watch()
        onStopOrDispose { viewModel.stopWatching() }
    }
    val phone = LocalView.current
    DisposableEffect(phone) {
        phone.keepScreenOn = true
        onDispose { phone.keepScreenOn = false }
    }
    ScreenPage(state, view, cursor, viewModel, viewModel.keyboard, haptics, onFullView)
}

/**
 * The PC's screen beside the other pages: the picture, which takes taps like the full view does, what can be done
 * with it, and the pad to work the PC with.
 */
@Composable
fun ScreenPage(
    state: RemoteUiState,
    view: ScreenView,
    cursor: ScreenCursor?,
    actions: PcScreenActions,
    keyboard: KeyboardSession,
    haptics: Haptics,
    onFullView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    val sideways = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val picture: @Composable (Modifier) -> Unit = { place ->
        Box(place.clip(MaterialTheme.shapes.medium).background(Color.Black), contentAlignment = Alignment.Center) {
            view.picture?.let { picture ->
                Picture(
                    picture = picture,
                    monitor = view.monitor,
                    cursor = cursor.takeIf { view.state == ScreenState.SHOWING },
                    covered = 0,
                    resets = 0,
                    preferences = state.preferences,
                    haptics = haptics,
                    onEvent = actions::send,
                    onZoomed = {},
                    description = stringResource(R.string.screen_description, state.deviceName),
                )
            }
            Status(
                state, view,
                onTypePin = { hidden = true; typing = true },
                showButton = !typing && !sideways,
                modifier = Modifier.padding(Spacing.sm),
            )
        }
    }
    val tools: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            if (view.monitors > 1) {
                ToolKey(Icons.Rounded.Monitor, stringResource(R.string.screen_monitor_of, view.monitor + 1, view.monitors), Modifier.weight(1.35f)) {
                    actions.showMonitor((view.monitor + 1) % view.monitors)
                }
            }
            // Held sideways, the phone's keyboard would leave nothing of this page. The full view makes room for it.
            if (!sideways) {
                ToolKey(Icons.Rounded.Keyboard, stringResource(R.string.screen_type), Modifier.weight(1f)) {
                    hidden = view.state == ScreenState.LOCKED
                    typing = !typing
                }
            }
            ToolKey(Icons.Rounded.Fullscreen, stringResource(R.string.screen_full_view), Modifier.weight(1f), onFullView)
        }
    }
    val pad: @Composable (Modifier) -> Unit = { TouchpadTab(state, onEvent = actions::send, haptics = haptics, modifier = it) }

    val shape = view.picture?.let { it.width.toFloat() / it.height } ?: USUAL_SHAPE
    if (sideways) {
        Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            picture(Modifier.weight(1.6f).fillMaxHeight())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                tools()
                pad(Modifier.weight(1f))
            }
        }
    } else {
        Column(modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            // A monitor that stands upright would leave no room for the pad at its full width.
            picture(
                Modifier
                    // While typing it is the phone's keyboard that takes the room, and the picture gives way.
                    .then(if (typing) Modifier.weight(1f, fill = false) else Modifier)
                    .fillMaxWidth()
                    .aspectRatio(shape.coerceAtLeast(1.2f)),
            )
            tools()
            if (typing) {
                TypingPanel(keyboard, haptics, hidden, onHide = { hidden = it }, onClose = { typing = false })
            } else {
                pad(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ToolKey(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    Surface(
        onClick = onClick,
        interactionSource = presses,
        shape = MaterialTheme.shapes.medium,
        color = Color.Transparent,
        modifier = modifier.raised(MaterialTheme.colorScheme.surfaceContainerHigh, pressed = pressed),
    ) {
        Row(
            Modifier.heightIn(min = 50.dp).padding(horizontal = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2)
        }
    }
}
