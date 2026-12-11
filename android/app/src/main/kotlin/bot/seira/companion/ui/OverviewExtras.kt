package bot.seira.companion.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.BotSetupStep
import bot.seira.companion.core.SystemPromptPreview
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import java.text.NumberFormat

/**
 * The Advanced-mode parts of the overview, as on the desktop Overview
 * (seira `OverviewSection.tsx`): setup ideas, "Read all" under the
 * instructions, the prompt preview and "View all" for the history.
 * [onSetup] is null when the bot cannot take a setup turn now.
 */
internal class OverviewExtras(
    val prompt: SystemPromptPreview?,
    val promptFailed: Boolean,
    val onOpenSection: (String) -> Unit,
    val onSetup: (() -> Unit)?,
    val onViewAll: () -> Unit = {},
)

internal object OverviewExtrasRules {
    /** The steps still to do, in the computer's order. */
    fun remaining(setup: List<BotSetupStep>): List<BotSetupStep> = setup.filter { !it.done }

    /** The phone's own words for a known step; null keeps the computer's label. */
    fun labelRes(id: String): Int? = when (id) {
        "identity" -> R.string.overview_setup_identity
        "soul" -> R.string.overview_setup_soul
        "folder" -> R.string.overview_setup_folder
        "apps" -> R.string.overview_setup_apps
        "schedule" -> R.string.overview_setup_schedule
        else -> null
    }
}

@Composable
internal fun SetupIdeasCard(setup: List<BotSetupStep>, extras: OverviewExtras) {
    val remaining = OverviewExtrasRules.remaining(setup)
    if (remaining.isEmpty()) return
    val colors = Seira.colors
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(colors.s2, shape)
            .padding(16.dp)
            .testTag("overview-setup-ideas"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.overview_setup_ideas), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(stringResource(R.string.overview_setup_optional), color = secondaryTint, fontSize = 13.sp)
        remaining.forEach { step ->
            val label = OverviewExtrasRules.labelRes(step.id)?.let { stringResource(it) } ?: step.label
            val section = step.section
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .then(
                        if (section != null) {
                            Modifier.clickable(role = Role.Button) { extras.onOpenSection(section) }
                        } else {
                            Modifier
                        },
                    )
                    .testTag("overview-setup-${step.id}"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(SeiraIcons.Circle, contentDescription = null, tint = colors.ink3, modifier = Modifier.size(14.dp))
                Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (section != null) {
                    Icon(SeiraIcons.ChevronRight, contentDescription = null, tint = colors.ink3, modifier = Modifier.size(16.dp))
                }
            }
        }
        extras.onSetup?.let { onSetup ->
            Button(onClick = onSetup, modifier = Modifier.testTag("overview-setup-with-bot")) {
                Text(stringResource(R.string.overview_setup_with_bot))
            }
            Text(stringResource(R.string.overview_setup_help), color = secondaryTint, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun ReadAllButton(extras: OverviewExtras) {
    TextButton(
        onClick = { extras.onOpenSection("soul") },
        modifier = Modifier.testTag("overview-read-all"),
    ) {
        Text(stringResource(R.string.overview_read_all))
    }
}

@Composable
internal fun ViewAllButton(extras: OverviewExtras) {
    TextButton(onClick = extras.onViewAll, modifier = Modifier.testTag("overview-view-all")) {
        Text(stringResource(R.string.overview_view_all))
    }
}

@Composable
internal fun PromptPreviewSection(extras: OverviewExtras) {
    var open by rememberSaveable { mutableStateOf(false) }
    val prompt = extras.prompt
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val title = if (prompt != null) {
        stringResource(
            R.string.overview_prompt_preview_count,
            numbers.format(prompt.totalBytes),
            numbers.format(prompt.approxTokens),
        )
    } else {
        stringResource(R.string.overview_prompt_preview)
    }
    val state = stringResource(if (open) R.string.overview_prompt_open else R.string.overview_prompt_closed)
    Column(
        modifier = Modifier.padding(horizontal = 20.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = state }
                .testTag("overview-prompt-preview"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Icon(
                if (open) SeiraIcons.ChevronUp else SeiraIcons.ChevronDown,
                contentDescription = null,
                tint = Seira.colors.ink3,
                modifier = Modifier.size(18.dp),
            )
        }
        if (open) {
            when {
                prompt != null -> {
                    prompt.sections.forEach { section -> PromptSectionRow(section, numbers) }
                    if (prompt.note.isNotBlank()) Text(prompt.note, color = secondaryTint, fontSize = 11.sp)
                }
                extras.promptFailed -> Text(stringResource(R.string.overview_prompt_failed), color = secondaryTint, fontSize = 13.sp)
                else -> Text(stringResource(R.string.overview_prompt_loading), color = secondaryTint, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun PromptSectionRow(section: SystemPromptPreview.Section, numbers: NumberFormat) {
    var open by rememberSaveable(section.id) { mutableStateOf(false) }
    val colors = Seira.colors
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.s2, shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clickable(role = Role.Button) { open = !open }
                .testTag("overview-prompt-section-${section.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(section.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(
                stringResource(R.string.overview_prompt_bytes, numbers.format(section.bytes)),
                fontSize = 13.sp,
                color = secondaryTint,
            )
        }
        if (open) {
            Text(
                section.text,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}
