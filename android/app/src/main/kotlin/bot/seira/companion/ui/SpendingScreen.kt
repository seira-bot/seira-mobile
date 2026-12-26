package bot.seira.companion.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Session
import bot.seira.companion.core.SpendingBudget
import bot.seira.companion.core.SpendingPeriod
import bot.seira.companion.core.SpendingReport
import bot.seira.companion.core.SpendingResult
import bot.seira.companion.core.SpendingShare
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.ChipChoiceRow
import bot.seira.companion.ui.settings.GroupCard
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira
import java.util.Locale

/**
 * The totals of the desktop's Spending page, to read only: the computer changes budgets and limits. As on the
 * desktop, only an owner or an admin has it, and only in Advanced mode.
 */
@Composable
internal fun SpendingScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    if (!advanced || connection?.canAdminister != true) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.spending_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(connection?.id) { LoadedSpending(session, live = status == Session.Status.Live) }
        }
    }
}

private data class LoadedPeriod(val period: SpendingPeriod, val result: SpendingResult)

@Composable
private fun LoadedSpending(session: Session, live: Boolean) {
    var period by remember { mutableStateOf(SpendingPeriod.MONTH) }
    var loaded by remember { mutableStateOf<LoadedPeriod?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(period, attempt, live) {
        // `period` is live state: a tap during the request must not relabel the answer.
        val asked = period
        val known = loaded?.takeIf { it.period == asked }?.result
        if (known !is SpendingResult.Report) loaded = null
        val result = session.loadSpending(asked)
        // A phone that lost its connection keeps the numbers that it has.
        if (result is SpendingResult.Report || known !is SpendingResult.Report) loaded = LoadedPeriod(asked, result)
    }

    // A late answer of another period never shows under the period that is chosen now.
    when (val result = loaded?.takeIf { it.period == period }?.result) {
        SpendingResult.NotAvailable -> Text(
            stringResource(R.string.spending_not_sent),
            color = Seira.colors.ink2,
            modifier = Modifier.padding(top = 8.dp),
        )
        else -> {
            GroupNote(stringResource(R.string.spending_note))
            GroupCard(Modifier.padding(top = 12.dp)) {
                ChipChoiceRow(
                    title = stringResource(R.string.spending_period),
                    options = SpendingPeriod.entries.map { stringResource(it.label) },
                    selectedIndex = period.ordinal,
                    onSelect = { period = SpendingPeriod.entries[it] },
                )
            }
            when (result) {
                is SpendingResult.Report -> SpendingGroups(result.report)
                SpendingResult.Failed -> Column(
                    modifier = Modifier.padding(top = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.spending_load_failed), color = Seira.colors.ink2)
                    PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
                }
                else -> Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
            }
        }
    }
}

@Composable
private fun SpendingGroups(report: SpendingReport) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    ReadOnlySettingsGroup(
        stringResource(R.string.spending_summary),
        listOf(
            ReadOnlySetting(stringResource(R.string.spending_cost), SpendingReport.cost(report.costUsd, locale)),
            ReadOnlySetting(stringResource(R.string.spending_tokens), SpendingReport.tokens(report.tokens, locale)),
        ),
    )
    if (report.turns == 0L) GroupNote(stringResource(R.string.spending_empty))
    if (report.notBilledUsd > 0) {
        GroupNote(stringResource(R.string.spending_not_billed, SpendingReport.cost(report.notBilledUsd, locale)))
    }
    if (report.unpricedTurns > 0) {
        GroupNote(stringResource(R.string.spending_unpriced, report.unpricedTurns.toString()))
    }
    report.budget?.let { budget ->
        ReadOnlySettingsGroup(
            stringResource(R.string.spending_budget),
            listOf(
                ReadOnlySetting(
                    stringResource(budget.label),
                    stringResource(
                        R.string.spending_budget_spent,
                        SpendingReport.cost(budget.spentUsd, locale),
                        SpendingReport.cost(budget.monthlyUsd, locale),
                        SpendingReport.percent(budget.percent, locale),
                    ),
                ),
            ),
        )
    }
    ReadOnlySettingsGroup(stringResource(R.string.spending_bot), report.bots.map { shareRow(it, locale) })
    ReadOnlySettingsGroup(stringResource(R.string.spending_model), report.models.map { shareRow(it, locale) })
}

@Composable
private fun shareRow(share: SpendingShare, locale: Locale): ReadOnlySetting {
    val tokens = SpendingReport.tokens(share.tokens, locale)
    val cost = share.costUsd?.takeIf { it > 0 }
    return ReadOnlySetting(
        if (share.privateBot) stringResource(R.string.spending_private_bot) else share.name,
        if (cost == null) tokens else "$tokens · ${SpendingReport.cost(cost, locale)}",
    )
}

private val SpendingPeriod.label: Int
    @StringRes get() = when (this) {
        SpendingPeriod.TODAY -> R.string.spending_today
        SpendingPeriod.WEEK -> R.string.spending_week
        SpendingPeriod.MONTH -> R.string.spending_month
        SpendingPeriod.LAST_MONTH -> R.string.spending_last_month
        SpendingPeriod.DAYS_30 -> R.string.spending_days_30
    }

private val SpendingBudget.label: Int
    @StringRes get() = when {
        reached -> R.string.spending_budget_reached
        nearing -> R.string.spending_budget_nearing
        else -> R.string.spending_budget_within
    }
