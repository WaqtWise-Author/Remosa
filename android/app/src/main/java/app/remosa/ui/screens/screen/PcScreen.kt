package app.remosa.ui.screens.screen

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remosa.R
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.InputEvent
import app.remosa.core.input.InputEvent.PointerAction
import app.remosa.core.input.KeyboardSession
import app.remosa.core.screen.Point
import app.remosa.core.screen.ScreenCursor
import app.remosa.core.screen.ScreenGestures
import app.remosa.core.screen.ScreenPicture
import app.remosa.core.screen.ScreenState
import app.remosa.core.screen.ScreenTouches
import app.remosa.core.screen.ScreenView
import app.remosa.core.screen.Viewport
import app.remosa.settings.UserPreferences
import app.remosa.ui.screens.remote.KeyBar
import app.remosa.ui.screens.remote.RemoteUiState
import app.remosa.ui.screens.remote.RemoteViewModel
import app.remosa.ui.screens.remote.TypingField
import app.remosa.ui.screens.remote.rememberTypingState
import app.remosa.ui.components.PrimaryButton
import app.remosa.ui.theme.Haptics
import app.remosa.ui.theme.Spacing
import app.remosa.ui.theme.rememberHaptics

/** What the picture of the PC's screen can ask for. */
interface PcScreenActions {
    fun send(event: InputEvent)
    fun watch()
    fun stopWatching()
    fun showMonitor(index: Int)
}

/** The PC's screen wired to the connection. It is only asked for while this is what the phone shows. */
@Composable
fun PcScreenRoute(viewModel: RemoteViewModel, onClose: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val view by viewModel.screen.collectAsStateWithLifecycle()
    val cursor by viewModel.screenCursor.collectAsStateWithLifecycle()

    LifecycleStartEffect(viewModel) {
        viewModel.watch()
        onStopOrDispose { viewModel.stopWatching() }
    }
    // Without a PC there is nothing here. The Remote says what happened.
    val gone = state.connection is ConnectionState.Failed || state.connection == ConnectionState.Disconnected
    var hadConnection by remember { mutableStateOf(false) }
    LaunchedEffect(gone) {
        if (!gone) hadConnection = true else if (hadConnection) onClose()
    }
    WholeScreen(upright = view.picture?.let { it.height > it.width } ?: false)

    PcScreen(state, view, cursor, viewModel, viewModel.keyboard, onClose)
}

/** Turns the phone the way the PC's monitor is, takes the system bars away, and keeps the phone awake. */
@Composable
private fun WholeScreen(upright: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    val view = LocalView.current
    SideEffect {
        activity.requestedOrientation =
            if (upright) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    DisposableEffect(activity, view) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

@Composable
fun PcScreen(
    state: RemoteUiState,
    view: ScreenView,
    cursor: ScreenCursor?,
    actions: PcScreenActions,
    keyboard: KeyboardSession,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics(state.preferences.hapticFeedback)
    var typing by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var covered by remember { mutableStateOf(0) }
    var zoomed by remember { mutableStateOf(false) }
    /** Goes up to ask the picture to show itself whole again. */
    var resets by remember { mutableStateOf(0) }
    val locked = view.state == ScreenState.LOCKED

    // The picture is as dark around as a monitor's edge, whatever the app's own colours are.
    Surface(modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            view.picture?.let { picture ->
                Picture(
                    picture = picture,
                    monitor = view.monitor,
                    cursor = cursor.takeIf { view.state == ScreenState.SHOWING },
                    covered = if (typing) covered else 0,
                    resets = resets,
                    preferences = state.preferences,
                    haptics = haptics,
                    onEvent = actions::send,
                    onZoomed = { zoomed = it },
                    description = stringResource(R.string.screen_description, state.deviceName),
                )
            }
            Status(
                state, view,
                onTypePin = { hidden = true; typing = true },
                showButton = !typing,
                modifier = Modifier
                    .align(if (typing) Alignment.TopCenter else Alignment.Center)
                    .safeDrawingPadding()
                    .padding(Spacing.lg),
            )
            if (typing) {
                TypingPanel(
                    keyboard, haptics, hidden,
                    onHide = { hidden = it },
                    onClose = { typing = false },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { covered = it.height },
                )
            }
            Tools(
                wide = wide,
                view = view,
                zoomed = zoomed,
                onClose = onClose,
                onKeyboard = { hidden = locked; typing = !typing },
                onWhole = { resets++ },
                onMonitor = { actions.showMonitor((view.monitor + 1) % view.monitors) },
                onHelp = { help = true },
                modifier = Modifier
                    .align(if (wide) (if (typing) Alignment.TopEnd else Alignment.CenterEnd) else Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(Spacing.xs),
            )
        }
    }
    if (help) HelpDialog(onDismiss = { help = false })
}

internal val RemoteUiState.deviceName: String
    get() = when (val now = connection) {
        is ConnectionState.Connected -> now.deviceName
        is ConnectionState.Reconnecting -> now.deviceName
        else -> ""
    }

// ── The picture ──────────────────────────────────────────────────────

@Composable
internal fun Picture(
    picture: ScreenPicture,
    monitor: Int,
    cursor: ScreenCursor?,
    covered: Int,
    resets: Int,
    preferences: UserPreferences,
    haptics: Haptics,
    onEvent: (InputEvent) -> Unit,
    onZoomed: (Boolean) -> Unit,
    description: String,
) {
    val density = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        var viewport by remember(picture, width, height) {
            mutableStateOf(Viewport(width, height, picture.width.toFloat(), picture.height.toFloat()).settled())
        }
        var touched by remember(picture) { mutableStateOf<Point?>(null) }
        LaunchedEffect(viewport.zoom > 1f) { onZoomed(viewport.zoom > 1f) }
        LaunchedEffect(resets) { if (resets > 0) viewport = viewport.copy(zoom = 1f).settled() }
        // When the phone's keyboard comes up, where the person was working must not end up behind it.
        LaunchedEffect(covered, width, height) {
            viewport = viewport.copy(covered = covered.toFloat()).settled()
            if (covered > 0) touched?.let { viewport = viewport.reveal(it) }
        }

        val currentMonitor by rememberUpdatedState(monitor)
        val currentEvent by rememberUpdatedState(onEvent)
        val touches = remember(picture, width, height) {
            object : ScreenTouches {
                override val canPan get() = viewport.canPan

                private fun send(at: Point, action: PointerAction, button: InputEvent.Button = InputEvent.Button.LEFT) {
                    touched = at
                    currentEvent(InputEvent.ScreenPointer(currentMonitor, at.x, at.y, action, button))
                }

                override fun click(at: Point, right: Boolean) {
                    // Beside the picture there is nothing to click.
                    val place = viewport.toPicture(at.x, at.y) ?: return
                    haptics.click()
                    send(place, PointerAction.CLICK, if (right) InputEvent.Button.RIGHT else InputEvent.Button.LEFT)
                }

                override fun point(at: Point) = send(viewport.nearest(at.x, at.y), PointerAction.MOVE)
                override fun press(at: Point) = send(viewport.nearest(at.x, at.y), PointerAction.PRESS)
                override fun release(at: Point) = send(viewport.nearest(at.x, at.y), PointerAction.RELEASE)

                override fun scroll(notches: Int, at: Point) {
                    haptics.tick()
                    currentEvent(InputEvent.Scroll(notches.toFloat()))
                }

                override fun pan(dx: Float, dy: Float) { viewport = viewport.pan(dx, dy) }
                override fun zoom(factor: Float, at: Point) { viewport = viewport.zoomBy(factor, at.x, at.y) }
                override fun held() = haptics.heavy()
            }
        }
        val gestures = remember(touches) { ScreenGestures(touches) }
        SideEffect {
            gestures.slop = SLOP_DP * density
            gestures.notch = NOTCH_DP * density / preferences.scrollSpeed.coerceAtLeast(0.1f)
            gestures.naturalScrolling = preferences.naturalScrolling
        }

        val image = remember(picture) { picture.bitmap.asImageBitmap() }
        val drawn = picture.drawn.collectAsState()
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = description }
                .pointerInput(gestures) {
                    try {
                        awaitPointerEventScope {
                            var now = 0L
                            while (true) {
                                // A finger that rests sends nothing, so time has to be looked at in between.
                                val event = if (gestures.waiting) withTimeoutOrNull(TICK_MS) { awaitPointerEvent() } else awaitPointerEvent()
                                if (event == null) {
                                    now += TICK_MS
                                    gestures.tick(now)
                                    continue
                                }
                                now = event.changes.maxOf { it.uptimeMillis }
                                val fingers = event.changes.filter { it.pressed }.sortedBy { it.id.value }
                                gestures.update(fingers.map { Point(it.position.x, it.position.y) }, now)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } finally {
                        gestures.cancel()
                    }
                },
        ) {
            // Read here, so that a new tile draws the picture again and nothing else.
            drawn.value
            withTransform({
                translate(viewport.left, viewport.top)
                scale(viewport.scale, viewport.scale, Offset.Zero)
            }) {
                // Seen very closely, a pixel should be a pixel.
                drawImage(image, filterQuality = if (viewport.scale >= 3f) FilterQuality.None else FilterQuality.Medium)
            }
            if (cursor?.visible == true) {
                val at = viewport.toPhone(Point(cursor.x, cursor.y))
                pointer(at, density)
            }
        }
    }
}

/** The arrow, always of a size that can be seen. (What the PC sends has no pointer on it.) */
private fun DrawScope.pointer(at: Point, density: Float) {
    val arrow = Path().apply {
        moveTo(0f, 0f)
        for ((x, y) in ARROW) lineTo(x * density, y * density)
        close()
    }
    translate(at.x, at.y) {
        drawPath(arrow, Color.White)
        drawPath(arrow, Color.Black, style = Stroke(width = 1.2f * density))
    }
}

private val ARROW = listOf(0f to 17f, 4f to 13.2f, 6.8f to 19.5f, 9.4f to 18.3f, 6.7f to 12.2f, 12f to 12f)

private const val SLOP_DP = 8f
private const val NOTCH_DP = 60f
private const val TICK_MS = 30L

// ── What is around it ────────────────────────────────────────────────

/** Says why there is no picture, or why it stands still. */
@Composable
internal fun Status(
    state: RemoteUiState,
    view: ScreenView,
    onTypePin: () -> Unit,
    showButton: Boolean,
    modifier: Modifier = Modifier,
) {
    val reconnecting = state.connection is ConnectionState.Reconnecting
    val text = when {
        reconnecting -> R.string.remote_reconnecting
        view.state == ScreenState.LOCKED -> R.string.screen_locked
        view.state == ScreenState.BUSY -> R.string.screen_busy
        view.state == ScreenState.UNAVAILABLE -> R.string.screen_unavailable
        view.picture == null -> R.string.screen_waiting
        else -> return
    }
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.widthIn(max = 420.dp).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            Modifier.padding(Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            if (reconnecting || view.state == null) CircularProgressIndicator()
            Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (!reconnecting && view.state == ScreenState.LOCKED && showButton) {
                PrimaryButton(onClick = onTypePin) { Text(stringResource(R.string.screen_type_pin)) }
            }
        }
    }
}

/** The few buttons there are, out of the way of the picture: beside it on a phone held sideways, above it otherwise. */
@Composable
private fun Tools(
    wide: Boolean,
    view: ScreenView,
    zoomed: Boolean,
    onClose: () -> Unit,
    onKeyboard: () -> Unit,
    onWhole: () -> Unit,
    onMonitor: () -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttons: @Composable () -> Unit = {
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.screen_close)) }
        IconButton(onClick = onKeyboard) { Icon(Icons.Rounded.Keyboard, stringResource(R.string.screen_keyboard)) }
        if (view.monitors > 1) {
            val description = stringResource(R.string.screen_next_monitor, view.monitor + 1, view.monitors)
            IconButton(onClick = onMonitor, modifier = Modifier.semantics { contentDescription = description }) {
                Text("${view.monitor + 1}/${view.monitors}", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (zoomed) IconButton(onClick = onWhole) { Icon(Icons.Rounded.ZoomOutMap, stringResource(R.string.screen_whole)) }
        IconButton(onClick = onHelp) { Icon(Icons.AutoMirrored.Rounded.HelpOutline, stringResource(R.string.screen_help)) }
    }
    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.55f), contentColor = Color.White, modifier = modifier) {
        if (wide) Column { buttons() } else Row { buttons() }
    }
}

/** Types on the PC with the phone's keyboard. Every key goes at once, since the result is there to be seen. */
@Composable
internal fun TypingPanel(
    keyboard: KeyboardSession,
    haptics: Haptics,
    hidden: Boolean,
    onHide: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typing = rememberTypingState(keyboard)
    val focus = remember { FocusRequester() }
    val phoneKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        phoneKeyboard?.show()
    }
    DisposableEffect(typing) { onDispose { typing.flush() } }

    // With the phone's keyboard open sideways there is hardly any picture left. The extra keys step aside then.
    val ime = WindowInsets.ime.getBottom(LocalDensity.current)
    val roomy = ime == 0 || LocalContext.current.resources.configuration.screenHeightDp >= 480
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.imePadding().padding(horizontal = Spacing.sm, vertical = Spacing.xs)) {
            TypingField(
                value = typing.field,
                onValueChange = typing::change,
                live = true,
                hidden = hidden,
                onBackspaceWithNothingToDelete = typing::backspaceWithNothingToDelete,
                focusRequester = focus,
                trailing = {
                    IconButton(onClick = { onHide(!hidden) }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            stringResource(if (hidden) R.string.keys_show_text else R.string.keys_hide_text),
                        )
                    }
                    IconButton(onClick = { typing.flush(); phoneKeyboard?.hide(); onClose() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.action_close))
                    }
                },
            )
            if (roomy) KeyBar(keyboard, haptics, beforeKey = typing::flush)
        }
    }
}

@Composable
private fun HelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.screen_help)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                for (line in listOf(R.string.screen_help_tap, R.string.screen_help_hold, R.string.screen_help_zoom, R.string.screen_help_scroll)) {
                    Text(stringResource(line), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}
