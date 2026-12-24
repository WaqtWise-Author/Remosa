package app.remosa.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.remosa.R
import app.remosa.ui.theme.Spacing

/** What has to be set up once on a PC that does not wake. Nothing tells the phone which of it is missing. */
@Composable
fun WakeHelp(modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Text(stringResource(R.string.devices_wake_failed_body))
        StepRow(1, stringResource(R.string.devices_wake_help_1))
        StepRow(2, stringResource(R.string.devices_wake_help_2))
        StepRow(3, stringResource(R.string.devices_wake_help_3))
        StepRow(4, stringResource(R.string.devices_wake_help_4))
    }
}
