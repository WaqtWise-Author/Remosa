package app.remosa.ui.screens.remote

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remosa.ui.components.raised
import app.remosa.ui.theme.RemosaTheme
import app.remosa.ui.theme.Spacing

/** The width each name needs in the bar, in dp for letters of [MEASURED_SP]. */
private val RemoteMode.share: Float
    get() = when (this) {
        RemoteMode.PAD -> 40f
        RemoteMode.KEYS -> 58f
        RemoteMode.COMMANDS -> 66f
        RemoteMode.MEDIA -> 43f
        RemoteMode.FILES -> 40f
        RemoteMode.SCREEN -> 48f
    }

/** The letters of the names, where there is room for them. */
private const val LABEL_SP = 14.3f

/** The letters that [share] was measured with. */
private const val MEASURED_SP = 11f

/** On a tablet the names would otherwise be far apart. */
private val WidestBar = 600.dp

/** How wide the bar is when it stands. */
internal val RailWidth = 100.dp

/** How much of [LABEL_SP] the names can have in a bar this [width] wide before one of them is cut. */
@Composable
private fun labelScale(pages: List<RemoteMode>, width: Dp): Float {
    val needed = pages.sumOf { it.share.toDouble() }.toFloat() * LABEL_SP / MEASURED_SP * LocalDensity.current.fontScale
    return ((width - Spacing.xs * 2).value / needed).coerceAtMost(1f)
}

/** The pages side by side, cut into the body of the remote. The one that is open stands up in the accent colour. */
@Composable
internal fun PageBar(pages: List<RemoteMode>, open: RemoteMode, onSelect: (RemoteMode) -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.widthIn(max = WidestBar).fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        BoxWithConstraints {
            val scale = labelScale(pages, maxWidth)
            Row(Modifier.padding(Spacing.xs)) {
                for (page in pages) PageKey(page, page == open, onSelect, Modifier.weight(page.share), scale)
            }
        }
    }
}

/** The same, one above the other: for a phone held sideways, where height is precious. */
@Composable
internal fun PageRail(pages: List<RemoteMode>, open: RemoteMode, onSelect: (RemoteMode) -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.width(RailWidth), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.padding(Spacing.xs)) {
            for (page in pages) PageKey(page, page == open, onSelect, Modifier.weight(1f, fill = false).width(RailWidth - Spacing.xs * 2))
        }
    }
}

@Composable
private fun PageKey(page: RemoteMode, open: Boolean, onSelect: (RemoteMode) -> Unit, modifier: Modifier, scale: Float = 1f) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    Surface(
        onClick = { onSelect(page) },
        interactionSource = presses,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        contentColor = if (open) RemosaTheme.extended.onSignal else MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .semantics {
                role = Role.Tab
                selected = open
            }
            .then(if (open) Modifier.raised(RemosaTheme.extended.signal, pressed = pressed) else Modifier),
    ) {
        Column(
            Modifier.heightIn(max = 73.dp).padding(vertical = Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(page.icon, contentDescription = null, modifier = Modifier.weight(1f, fill = false).size(26.dp))
            Text(
                stringResource(page.label),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = (LABEL_SP * scale).sp, letterSpacing = 0.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
