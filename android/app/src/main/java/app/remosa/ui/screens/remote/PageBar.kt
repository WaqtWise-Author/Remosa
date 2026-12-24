package app.remosa.ui.screens.remote

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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

/** The width each name needs in the bar, in dp for letters of the ordinary size. */
private val RemoteMode.share: Float
    get() = when (this) {
        RemoteMode.PAD -> 40f
        RemoteMode.KEYS -> 58f
        RemoteMode.COMMANDS -> 66f
        RemoteMode.MEDIA -> 43f
        RemoteMode.FILES -> 40f
        RemoteMode.SCREEN -> 48f
    }

private const val LABEL_SP = 11f

/** Whether every name can be written in full in a bar this [width] wide, with letters as large as the phone's setting. */
@Composable
internal fun pageBarFits(pages: List<RemoteMode>, width: Dp): Boolean = labelScale(pages, width) >= 1f

/** How much of the phone's letter size the names can have before one of them is cut. */
@Composable
private fun labelScale(pages: List<RemoteMode>, width: Dp): Float =
    (width - Spacing.xs * 2).value / (pages.sumOf { it.share.toDouble() }.toFloat() * LocalDensity.current.fontScale)

/** The pages side by side, cut into the body of the remote. The one that is open stands up in the accent colour. */
@Composable
internal fun PageBar(pages: List<RemoteMode>, open: RemoteMode, onSelect: (RemoteMode) -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        BoxWithConstraints {
            val scale = labelScale(pages, maxWidth).coerceAtMost(1f)
            Row(Modifier.padding(Spacing.xs)) {
                for (page in pages) PageKey(page, page == open, onSelect, Modifier.weight(page.share), scale)
            }
        }
    }
}

/** The same, one above the other: for a phone held sideways, where height is precious. */
@Composable
internal fun PageRail(pages: List<RemoteMode>, open: RemoteMode, onSelect: (RemoteMode) -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.width(84.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.padding(Spacing.xs)) {
            for (page in pages) PageKey(page, page == open, onSelect, Modifier.weight(1f, fill = false).width(76.dp))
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
            Modifier.heightIn(max = 56.dp).padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(page.icon, contentDescription = null, modifier = Modifier.weight(1f, fill = false).size(20.dp))
            Text(
                stringResource(page.label),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = (LABEL_SP * scale).sp, letterSpacing = 0.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
