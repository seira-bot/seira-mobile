package bot.seira.companion.ui.usage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.EngineLimit
import bot.seira.companion.core.EngineUsage
import bot.seira.companion.core.UsageTone
import bot.seira.companion.core.usageRows
import bot.seira.companion.ui.UsageRowView
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import java.util.Locale

@Composable
internal fun EngineMarkIcon(driver: String, size: Dp, modifier: Modifier = Modifier) {
    val mark = PlanUsageRules.mark(driver)
    when {
        mark == null -> Icon(SeiraIcons.Gauge, contentDescription = null, tint = Seira.colors.ink2, modifier = modifier.size(size))
        mark.tinted -> Icon(painterResource(mark.drawable), contentDescription = null, tint = Seira.colors.ink, modifier = modifier.size(size))
        else -> Image(painterResource(mark.drawable), contentDescription = null, modifier = modifier.size(size))
    }
}

@Composable
private fun toneColor(tone: UsageTone, fine: Color): Color = when (tone) {
    UsageTone.FINE -> fine
    UsageTone.NEAR -> Seira.colors.warning
    UsageTone.OUT -> Seira.colors.danger
}

private fun toneOf(left: Int): UsageTone = when {
    left <= 0 -> UsageTone.OUT
    left <= 100 - EngineUsage.nearLimitPercent.toInt() -> UsageTone.NEAR
    else -> UsageTone.FINE
}

/** Two rings around the plan's mark: the outer one for the week, the inner one for 5 hours. */
@Composable
private fun PlanRingMark(ring: PlanRing, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    val track = colors.hairline
    val outerColor = ring.outerLeft?.let { toneColor(toneOf(it), colors.accent) } ?: track
    val innerColor = ring.innerLeft?.let { toneColor(toneOf(it), colors.ink2) } ?: track
    Box(modifier = modifier.size(36.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(36.dp)) {
            val width = 3.dp.toPx()
            fun ring(inset: Float, left: Int?, color: Color) {
                val arc = Size(size.width - 2 * inset, size.height - 2 * inset)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(width))
                if (left != null) {
                    drawArc(color, -90f, 360f * left.coerceIn(0, 100) / 100f, false, Offset(inset, inset), arc, style = Stroke(width, cap = StrokeCap.Round))
                }
            }
            ring(width / 2, ring.outerLeft, outerColor)
            if (ring.innerLeft != null) ring(width / 2 + 5.dp.toPx(), ring.innerLeft, innerColor)
        }
        EngineMarkIcon(ring.driver, size = 14.dp)
    }
}

@Composable
private fun ringDescription(ring: PlanRing): String {
    val parts = listOfNotNull(
        ring.weeklyLeft?.let { stringResource(R.string.plan_usage_week_left, it) },
        ring.fiveHourLeft?.let { stringResource(R.string.plan_usage_five_hour_left, it) },
    ).ifEmpty { listOf(stringResource(R.string.settings2_usage_left, ring.left)) }
    return (listOf(ring.name) + parts).joinToString(", ")
}

/** The drawer card above Settings: one ring per plan. A tap opens the bars. */
@Composable
internal fun PlanUsageCard(rings: List<PlanRing>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(16.dp)
    val title = stringResource(R.string.ai_usage_title)
    val description = (listOf(title) + rings.map { ringDescription(it) }).joinToString(". ")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.s1, shape)
            .border(1.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("home-drawer-plan-usage"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 12.sp, color = colors.ink2, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.plan_usage_legend), fontSize = 12.sp, color = colors.ink3)
        }
        rings.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { ring ->
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlanRingMark(ring)
                        Column {
                            Text(ring.name, fontSize = 12.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                stringResource(R.string.plan_usage_percent, ring.outerLeft ?: ring.left),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (ring.tone == UsageTone.FINE) colors.ink else colors.warningText,
                            )
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Every plan's 5-hour and weekly bars, from the drawer card or the chat chip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanUsageSheet(engines: List<EngineLimit>, onDetails: () -> Unit, onDismiss: () -> Unit) {
    val colors = Seira.colors
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val plans = PlanUsageRules.rings(engines).mapNotNull { ring -> engines.firstOrNull { it.engine == ring.engine }?.let { ring to it } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.sheet,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("plan-usage-sheet"),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ai_usage_title),
                style = SeiraType.title2,
                color = colors.ink,
                modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
            )
            plans.forEach { (ring, limit) ->
                val shape = RoundedCornerShape(20.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.s1, shape)
                        .border(1.dp, colors.hairline, shape)
                        .padding(14.dp)
                        .testTag("plan-usage-sheet.${ring.engine}"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        EngineMarkIcon(ring.driver, size = 20.dp)
                        Text(ring.name, style = SeiraType.headline, color = colors.ink)
                    }
                    usageRows(limit).forEach { UsageRowView(it, locale = locale) }
                }
            }
            Text(
                stringResource(R.string.plan_usage_note),
                style = SeiraType.caption,
                color = colors.ink2,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .clip(CircleShape)
                    .background(colors.primary, CircleShape)
                    .clickable(role = Role.Button, onClick = onDetails)
                    .testTag("plan-usage-details"),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.plan_usage_details), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onPrimary)
            }
        }
    }
}
