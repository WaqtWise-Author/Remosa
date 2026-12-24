package app.remosa.ui.screens.remote

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import app.remosa.R
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.theme.Haptics
import app.remosa.ui.theme.Spacing

/**
 * A keyboard for the PC, and nothing else.
 *
 * The page is a whole PC keyboard ([KeyGrid]) under a line to type on. Tapping the line opens the
 * phone's own keyboard, so autocorrect, swipe typing, voice and every language work, and what is
 * typed is sent to the PC ([app.remosa.core.input.TypingBridge]). While it is open, the keys it lacks
 * ([KeyBar]) take the place of the PC keyboard, right above it, with the line on top of them.
 *
 * Held sideways the phone has no room for the line: its own keyboard would fill the screen.
 */
@Composable
fun KeyboardTab(
    state: RemoteUiState,
    keyboard: KeyboardSession,
    haptics: Haptics,
    modifier: Modifier = Modifier,
    phoneKeyboardOpen: Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var hidden by rememberSaveable { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    val typing = rememberTypingState(keyboard)
    val focus = remember { FocusRequester() }

    // Text typed so far must reach the PC before a key does, or the key arrives ahead of it.
    val beforeKey: () -> Unit = typing::flush

    Column(modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (phoneKeyboardOpen) Spacer(Modifier.weight(1f))
        if (!landscape) {
            TypingField(
                value = typing.field,
                onValueChange = typing::change,
                live = state.preferences.sendKeysAtOnce,
                hidden = hidden,
                onBackspaceWithNothingToDelete = typing::backspaceWithNothingToDelete,
                focusRequester = focus,
                trailing = {
                    if (typing.field.text.isNotEmpty()) {
                        IconButton(onClick = typing::clear, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.keys_clear))
                        }
                    }
                    IconButton(onClick = { hidden = !hidden }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(if (hidden) R.string.keys_show_text else R.string.keys_hide_text),
                        )
                    }
                    IconButton(onClick = { help = true }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = stringResource(R.string.keys_menu_help))
                    }
                },
            )
            if (!state.overWifi) {
                Text(
                    stringResource(R.string.keys_bt_limits),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (phoneKeyboardOpen) {
            KeyBar(keyboard, haptics, beforeKey)
        } else {
            KeyGrid(keyboard, haptics, Modifier.weight(1f), beforeKey)
        }
    }

    if (help) KeyHelpSheet(onDismiss = { help = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyHelpSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Spacing.xl)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(stringResource(R.string.keys_help_title), style = MaterialTheme.typography.headlineSmall)
            for (line in listOf(
                R.string.keys_help_type,
                R.string.keys_help_chord,
                R.string.keys_help_lock,
                R.string.keys_help_hold,
                R.string.keys_help_fn,
            )) {
                Text(stringResource(line), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
