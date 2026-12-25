package bot.seira.companion.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.AboutLine
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Session
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

/** [computer] is null while no computer is connected. */
@Composable
internal fun AboutSheet(session: Session, computer: Connection?, appVersion: String, onDismiss: () -> Unit) {
    var computerVersion by remember(computer?.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(computer?.id) {
        if (computer != null) computerVersion = session.serverEnvironment()?.version
    }
    SettingsSheet(title = stringResource(R.string.settings_help_about), onDismiss = onDismiss, tag = "about-sheet") {
        Column(modifier = Modifier.padding(bottom = 20.dp)) {
            AboutLine.lines(appVersion, computer?.name, computerVersion).forEach { line ->
                Text(
                    text = when (line) {
                        is AboutLine.App -> stringResource(R.string.settings_about_version, line.version)
                        is AboutLine.Computer ->
                            stringResource(R.string.settings_about_connected_to, line.name, line.version)
                    },
                    style = SeiraType.body,
                    color = Seira.colors.ink2,
                )
            }
        }
        SheetTextButton(text = stringResource(R.string.mobile_a11y_close), onClick = onDismiss)
    }
}
