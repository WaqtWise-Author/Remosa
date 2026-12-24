package app.remosa.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.remosa.ui.theme.RemosaTheme
import app.remosa.ui.theme.Spacing

/** How far a key stands above the body of the remote. */
private val KeyDepth = 3.dp

/**
 * A key that stands up from the body of the remote, as on a real one: its [face] over a darker lip.
 * While [pressed] it goes down into the lip.
 */
fun Modifier.raised(face: Color, corner: Dp = 14.dp, pressed: Boolean = false): Modifier = drawBehind {
    val radius = CornerRadius(minOf(corner.toPx(), size.minDimension / 2))
    val depth = KeyDepth.toPx()
    val shade = if (face.luminance() < 0.15f) Color.Black.copy(alpha = 0.55f) else Color(0xFF3A4350).copy(alpha = 0.24f)
    drawRoundRect(shade.compositeOver(face), cornerRadius = radius)
    drawRoundRect(
        face,
        topLeft = Offset(0f, if (pressed) depth * 0.7f else 0f),
        size = Size(size.width, size.height - depth),
        cornerRadius = radius,
    )
}

/** The way forward on a page: the one button in the full accent colour. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = RemosaTheme.extended.signal,
            contentColor = RemosaTheme.extended.onSignal,
        ),
        contentPadding = contentPadding,
        content = content,
    )
}

/** Draws whether something is on. The row it sits in handles the tap. */
@Composable
fun StateSwitch(checked: Boolean, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        colors = SwitchDefaults.colors(checkedTrackColor = RemosaTheme.extended.signal, checkedThumbColor = Color.White),
    )
}

/** A light panel on the body of the app, holding rows that belong together. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = Spacing.screen)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        content = content,
    )
}
