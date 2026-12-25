package app.remosa.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.remosa.R
import app.remosa.ui.components.Panel
import app.remosa.ui.theme.Spacing

/** What each one does, and how it is made. */
private val GESTURES = listOf(
    R.string.gesture_move to R.string.gesture_move_how,
    R.string.gesture_click to R.string.gesture_click_how,
    R.string.gesture_double to R.string.gesture_double_how,
    R.string.gesture_right to R.string.gesture_right_how,
    R.string.gesture_middle to R.string.gesture_middle_how,
    R.string.gesture_scroll to R.string.gesture_scroll_how,
    R.string.gesture_drag to R.string.gesture_drag_how,
    R.string.gesture_select to R.string.gesture_select_how,
)

/** What the fingers do on the touchpad. */
@Composable
fun GesturesScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    SettingsScaffold(title = stringResource(R.string.settings_gestures), onBack = onBack, modifier = modifier) {
        Panel {
            for ((what, how) in GESTURES) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.md)) {
                    Text(stringResource(what), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
