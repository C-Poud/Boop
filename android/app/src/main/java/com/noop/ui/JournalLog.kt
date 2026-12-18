package com.noop.ui

import com.noop.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noop.data.JournalEntry
import java.time.LocalDate

// MARK: - Native journal logging (pure helpers + the Insights logging card)

/** Native answers are written under this dedicated source id, NEVER under "my-whoop": journal's
 *  PK is (deviceId, day, question) and has no source column, so a CSV re-import would silently
 *  overwrite in-app answers (and clears could delete imported rows). */
const val JOURNAL_DEVICE_ID = "noop-journal"

/** Starter behaviour catalog (mirrors WHOOP's most popular journal questions, full-question
 *  phrasing matching the export style). Question strings are opaque exact-match labels to the
 *  effects engine, so imported question strings lead the catalog resolution.
 *  They are DATA, not UI literals, stored verbatim in the journal table and never localised.
 *  Mirrors macOS JournalCatalogStore.starterQuestions value-for-value. */
val STARTER_JOURNAL_QUESTIONS: List<String> = listOf(
    "Did you drink any alcohol?",
    "Did you have caffeine late in the day?",
    "Did you view a screen in bed?",
    "Did you eat close to bedtime?",
    "Did you feel stressed?",
    "Did you use a sauna?",
    "Did you share your bed?",
    "Did you feel sick or ill?",
    "Did you take magnesium?",
    "Did you read before bed?",
    // Boop: Android-only addition so breathing days can be linked to recovery.
    "Did you do Wim Hof breathing?",
)

/** Dedup/identity key for a question. Normalises ALL whitespace, leading/trailing AND internal
 *  runs collapse to a single space, then lowercases. A WHOOP export commonly leaves a trailing
 *  newline or non-breaking space on a journal cell; folding it here is what keeps an imported
 *  "Did you take magnesium?\n" from sitting beside the starter "Did you take magnesium?" as two
 *  separate rows (#224). The DISPLAYED string stays verbatim, only the match key is normalised, 
 *  so the stored behaviour key the effects engine joins on is untouched.
 *  Kept value-for-value in step with macOS `JournalCatalogStore.norm` (JournalCatalog.swift). */
internal fun normJournalKey(s: String): String =
    // Collapse every run of whitespace to a single space, then trim + lowercase. Uses Kotlin's
    // `Char.isWhitespace()` (Unicode-aware, it includes non-breaking space U+00A0 etc.) rather than
    // a regex: the previous `Regex("(?U)\\s+")` compiled on the desktop JVM but THREW
    // PatternSyntaxException on Android's ICU engine (the `(?U)` inline flag is unsupported there),
    // crashing the Insights screen for anyone with journal entries to merge (#224/#267). Matches the
    // Swift `.whitespacesAndNewlines` normalisation value-for-value.
    buildString {
        var prevSpace = true // suppress leading whitespace
        for (c in s) {
            if (c.isWhitespace()) {
                if (!prevSpace) append(' ')
                prevSpace = true
            } else {
                append(c)
                prevSpace = false
            }
        }
    }.trim().lowercase()

/** Union of imported + native entries; on a (day, question) collision the NATIVE row wins (the
 *  in-app answer is the user's most recent explicit action and stays editable). */
internal fun mergeJournalEntries(
    imported: List<JournalEntry>,
    native: List<JournalEntry>,
): List<JournalEntry> {
    val byKey = LinkedHashMap<Pair<String, String>, JournalEntry>()
    for (e in imported) byKey[e.day to e.question] = e
    for (e in native) byKey[e.day to e.question] = e
    return byKey.values.sortedWith(compareBy({ it.day }, { it.question }))
}

/** Importer convention (WhoopCsvImporter.parseJournal): journal day = the wake/cycle day whose
 *  morning recovery the previous ~24 h affected. "Log today" = answers about yesterday / last
 *  night, attributed to TODAY's local day key; daysBack=1 edits yesterday; daysBack=-1 logs ahead
 *  for TOMORROW (today's activities inform tomorrow's recovery). */
internal fun journalDayKey(daysBack: Long = 0L, today: LocalDate = LocalDate.now()): String =
    today.minusDays(daysBack).toString()

/** How many days back the journal day picker can reach (#656): today (0) plus the 6 prior days = a
 *  7-day backfill window, plus Tomorrow (-1). Bounded on purpose — journal answers feed the
 *  correlation engine, so unbounded backfill of stale days would distort it (matches WHOOP's limited
 *  retroactive window and the strip the Today widget shows). */
internal const val JOURNAL_BACKFILL_DAYS = 6

/** Short chip label for a journal day-picker [offset] (daysBack; -1 = Tomorrow). Hardcoded English to
 *  match the sibling Yesterday/Today/Tomorrow chips. */
internal fun journalDayChipLabel(offset: Long): String = when (offset) {
    -1L -> "Tomorrow"
    0L -> "Today"
    1L -> "Yesterday"
    else -> "$offset days ago"
}

// MARK: - Custom-question persistence
//
// Stored in the shared "noop_prefs" file under a "noop."-prefixed key, newline-joined (a string
// set loses order). Kept here rather than in NoopPrefs so the logging card is self-contained.

private const val JOURNAL_PREFS = "noop_prefs"
private const val JOURNAL_CUSTOM_KEY = "noop.journalCustomQuestions"
private const val JOURNAL_HIDDEN_KEY = "noop.journalHiddenQuestions"

private fun loadJournalList(context: Context, key: String): List<String> =
    (context.getSharedPreferences(JOURNAL_PREFS, Context.MODE_PRIVATE)
        .getString(key, "") ?: "")
        .split('\n').map { it.trim() }.filter { it.isNotEmpty() }

private fun saveJournalList(context: Context, key: String, questions: List<String>) {
    context.getSharedPreferences(JOURNAL_PREFS, Context.MODE_PRIVATE)
        .edit().putString(key, questions.joinToString("\n")).apply()
}

internal fun loadCustomJournalQuestions(context: Context): List<String> =
    loadJournalList(context, JOURNAL_CUSTOM_KEY)

internal fun saveCustomJournalQuestions(context: Context, questions: List<String>) =
    saveJournalList(context, JOURNAL_CUSTOM_KEY, questions)

internal fun loadHiddenJournalQuestions(context: Context): List<String> =
    loadJournalList(context, JOURNAL_HIDDEN_KEY)

internal fun saveHiddenJournalQuestions(context: Context, questions: List<String>) =
    saveJournalList(context, JOURNAL_HIDDEN_KEY, questions)

// MARK: - The logging card (hosted at the top of Insights)

/**
 * Yes/no chips and numeric fields for the merged behaviour catalog, grouped into collapsible blocks,
 * plus a custom-item field. Tri-state: no answer logged → neither chip filled; tapping the selected
 * chip again clears the answer (deletes the native row, imported rows are never touched). Numeric
 * items commit a value; the value writes answeredYes=true too so effects still see the logged day.
 * Edit mode adds rename / regroup / convert / remove per item. Renaming keeps the stored KEY
 * (`canonical`) so a WHOOP import still lines up. Mirrors the macOS JournalLogCard.
 */
@Composable
fun JournalLogCard(
    items: List<JournalCatalogItem>,
    answers: Map<String, Boolean>,
    numericAnswers: Map<String, Double> = emptyMap(),
    dayOffset: Long,
    onDayOffset: (Long) -> Unit,
    onAnswer: (String, Boolean) -> Unit,
    onNumeric: (String, Double) -> Unit,
    onClear: (String) -> Unit,
    onAddCustom: (String, JournalKind, JournalGroup) -> Unit,
    onRename: (String, String) -> Unit = { _, _ -> },
    onSetGroup: (String, JournalGroup) -> Unit = { _, _ -> },
    onSetKind: (String, JournalKind) -> Unit = { _, _ -> },
    onRemoveQuestion: (String) -> Unit = {},
    onRestoreQuestion: (String) -> Unit = {},
    /** Boop: quick picks for the Add-habit sheet (built-in + imported questions not on the list yet). */
    suggestions: List<JournalSuggestion> = emptyList(),
    onAdopt: (JournalSuggestion) -> Unit = {},
) {
    var editing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<JournalCatalogItem?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        // Header: title/overline on the left, the Tomorrow/Today/Yesterday toggle (or Edit/Done) on the right.
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Overline("Log")
                Text(
                    uiString(R.string.l10n_journal_log_journal_57d7f743),
                    style = NoopType.title2,
                    color = Palette.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (editing) {
                JournalChip("Done", selected = true) { editing = false }
            } else {
                JournalChip("Edit", selected = false) { editing = true }
            }
        }
        // Day picker (#656): a bounded, scrollable range — Tomorrow back through the last 7 days — so any
        // recent day can be backfilled (was Yesterday/Today/Tomorrow only). Chronological left→right
        // (oldest → Tomorrow, #443); auto-scrolls to the selected day, so a deep-link from the Today
        // journal widget lands on that day's chip. Only when not editing.
        if (!editing) {
            JournalWeekStrip(dayOffset = dayOffset, onDayOffset = onDayOffset)
            JournalTilesBody(
                items = items,
                answers = answers,
                numericAnswers = numericAnswers,
                dayOffset = dayOffset,
                onAnswer = onAnswer,
                onNumeric = onNumeric,
                onClear = onClear,
                suggestions = suggestions,
                onAdopt = onAdopt,
                onAddCustom = onAddCustom,
            )
            JournalReflectSection(dayOffset = dayOffset)
        }
        if (editing) NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when {
                        editing ->
                            "Rename, regroup, or remove an item to tidy your list. Renaming keeps the " +
                                "original question behind the scenes, so a WHOOP import still lines up. " +
                                "Custom items are deleted; built-in ones are hidden and can be restored below."
                        dayOffset == -1L ->
                            "Logging ahead for tomorrow: today's activities inform tomorrow's " +
                                "recovery, just as yesterday's are reflected in today's. Tomorrow's " +
                                "answers line up with tomorrow's morning."
                        else ->
                            "Answers are about the night and day leading into this morning, the " +
                                "same attribution a WHOOP export uses, so logged and imported days " +
                                "line up."
                    },
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
                // Grouped, collapsible blocks in the fixed display order. Empty groups hide outside edit.
                JournalGroup.displayOrder.forEach { group ->
                    val groupItems = items.filter { it.group == group }
                        .sortedWith(compareBy({ it.sortIndex }, { it.display }))
                    if (groupItems.isNotEmpty() || editing) {
                        JournalGroupBlock(
                            group = group,
                            items = groupItems,
                            editing = editing,
                            answers = answers,
                            numericAnswers = numericAnswers,
                            onAnswer = onAnswer,
                            onNumeric = onNumeric,
                            onClear = onClear,
                            onStartRename = { renaming = it },
                            onSetGroup = onSetGroup,
                            onSetKind = onSetKind,
                            onRemoveQuestion = onRemoveQuestion,
                            onRestoreQuestion = onRestoreQuestion,
                        )
                    }
                }
                JournalDivider()
                JournalAddRow(onAddCustom = onAddCustom)
            }
        }
    }

    renaming?.let { item ->
        JournalRenameDialog(
            item = item,
            onDismiss = { renaming = null },
            onSave = { name -> onRename(item.canonical, name); renaming = null },
        )
    }
}

/** One collapsible group of journal items. Header shows the group title + count + a collapse chevron. */
@Composable
private fun JournalGroupBlock(
    group: JournalGroup,
    items: List<JournalCatalogItem>,
    editing: Boolean,
    answers: Map<String, Boolean>,
    numericAnswers: Map<String, Double>,
    onAnswer: (String, Boolean) -> Unit,
    onNumeric: (String, Double) -> Unit,
    onClear: (String) -> Unit,
    onStartRename: (JournalCatalogItem) -> Unit,
    onSetGroup: (String, JournalGroup) -> Unit,
    onSetKind: (String, JournalKind) -> Unit,
    onRemoveQuestion: (String) -> Unit,
    onRestoreQuestion: (String) -> Unit,
) {
    var collapsed by remember(group) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { collapsed = !collapsed },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(group.title.uppercase(), style = NoopType.overline, color = Palette.textTertiary)
            Spacer(Modifier.width(6.dp))
            Text(uiString(R.string.l10n_journal_log_items_size_f76ab912, items.size), style = NoopType.caption, color = Palette.textTertiary)
            Spacer(Modifier.weight(1f))
            Text(if (collapsed) "▸" else "▾", style = NoopType.caption, color = Palette.textTertiary)
        }
        if (!collapsed) {
            items.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        item.display,   // display = rename ?? canonical; data, not a UI literal
                        style = NoopType.body,
                        color = if (item.hidden) Palette.textTertiary else Palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        item.hidden -> JournalChip("Restore", selected = false) { onRestoreQuestion(item.canonical) }
                        editing -> JournalItemEditControls(
                            item = item,
                            onStartRename = { onStartRename(item) },
                            onSetGroup = { onSetGroup(item.canonical, it) },
                            onSetKind = { onSetKind(item.canonical, it) },
                            onRemove = { onRemoveQuestion(item.canonical) },
                        )
                        item.kind.isNumeric -> JournalNumericField(
                            item = item,
                            value = numericAnswers[item.canonical],
                            onCommit = { onNumeric(item.canonical, it) },
                            onClear = { onClear(item.canonical) },
                        )
                        else -> {
                            JournalChip("Yes", selected = answers[item.canonical] == true) {
                                if (answers[item.canonical] == true) onClear(item.canonical) else onAnswer(item.canonical, true)
                            }
                            Spacer(Modifier.width(6.dp))
                            JournalChip("No", selected = answers[item.canonical] == false) {
                                if (answers[item.canonical] == false) onClear(item.canonical) else onAnswer(item.canonical, false)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compact numeric log field: current value or a placeholder, commits a Double, with -/+ steppers. */
@Composable
private fun JournalNumericField(
    item: JournalCatalogItem,
    value: Double?,
    onCommit: (Double) -> Unit,
    onClear: () -> Unit,
) {
    var text by remember(value) { mutableStateOf(value?.let { formatNumeric(it) } ?: "") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        JournalChip("−", selected = false) { onCommit(((value ?: 0.0) - 1).coerceAtLeast(0.0)) }
        Spacer(Modifier.width(4.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { new ->
                text = new
                new.replace(',', '.').toDoubleOrNull()?.let { onCommit(it) }
            },
            placeholder = { Text("—", style = NoopType.body, color = Palette.textTertiary) },
            singleLine = true,
            textStyle = NoopType.body,
            colors = journalFieldColors(),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.width(72.dp),
        )
        item.kind.unitLabel?.takeIf { it.isNotEmpty() }?.let { unit ->
            Spacer(Modifier.width(4.dp))
            Text(unit, style = NoopType.footnote, color = Palette.textTertiary)
        }
        Spacer(Modifier.width(4.dp))
        JournalChip("+", selected = false) { onCommit((value ?: 0.0) + 1) }
        if (value != null) {
            Spacer(Modifier.width(4.dp))
            Text("✕", style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.clickable { onClear() })
        }
    }
}

private fun formatNumeric(v: Double): String =
    if (v == Math.floor(v) && !v.isInfinite()) v.toInt().toString() else String.format("%.1f", v)

/** Edit-mode per-item controls: rename, change group, convert type, remove. */
@Composable
private fun JournalItemEditControls(
    item: JournalCatalogItem,
    onStartRename: () -> Unit,
    onSetGroup: (JournalGroup) -> Unit,
    onSetKind: (JournalKind) -> Unit,
    onRemove: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var groupMenuOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            Text("⋯", style = NoopType.body, color = Palette.textSecondary,
                modifier = Modifier.clickable { menuOpen = true }.padding(horizontal = 8.dp))
            androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(uiString(R.string.l10n_journal_log_rename_94ac9a58)) },
                    onClick = { menuOpen = false; onStartRename() },
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(uiString(R.string.l10n_journal_log_group_995a11e5)) },
                    onClick = { menuOpen = false; groupMenuOpen = true },
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (item.kind.isNumeric) "Change to Yes/No" else "Change to Number") },
                    onClick = {
                        menuOpen = false
                        onSetKind(if (item.kind.isNumeric) JournalKind.Bool else JournalKind.Numeric(null))
                    },
                )
            }
            androidx.compose.material3.DropdownMenu(expanded = groupMenuOpen, onDismissRequest = { groupMenuOpen = false }) {
                JournalGroup.displayOrder.forEach { g ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(g.title) },
                        onClick = { groupMenuOpen = false; onSetGroup(g) },
                    )
                }
            }
        }
        JournalRemoveButton(isCustom = item.custom) { onRemove() }
    }
}

/** Rename dialog: display-name field + the honest "history stays under the original question" note. */
@Composable
private fun JournalRenameDialog(
    item: JournalCatalogItem,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(item.displayName ?: item.canonical) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiString(R.string.l10n_journal_log_rename_item_3d21d6ca)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(uiString(R.string.l10n_journal_log_display_name_c7874aaa)) },
                    singleLine = true,
                    colors = journalFieldColors(),
                )
                Text(
                    uiString(R.string.l10n_journal_log_history_stays_under_the_original_question_dc91ce89),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
        },
        confirmButton = { Text(uiString(R.string.l10n_journal_log_save_efc007a3), color = Palette.accent, modifier = Modifier.clickable { onSave(draft) }.padding(8.dp)) },
        dismissButton = { Text(uiString(R.string.l10n_journal_log_cancel_77dfd213), color = Palette.textSecondary, modifier = Modifier.clickable { onDismiss() }.padding(8.dp)) },
    )
}

/** The add-a-custom-item row: text field + a Yes/No↔Number type toggle + a group picker + Add. */
@Composable
private fun JournalAddRow(onAddCustom: (String, JournalKind, JournalGroup) -> Unit) {
    var draft by remember { mutableStateOf("") }
    var numeric by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf(JournalGroup.Other) }
    var groupMenu by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(uiString(R.string.l10n_journal_log_add_a_custom_item_0dbd8f7c), style = NoopType.body, color = Palette.textTertiary) },
                singleLine = true,
                textStyle = NoopType.body,
                colors = journalFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            JournalChip(if (numeric) "Number" else "Yes/No", selected = numeric) { numeric = !numeric }
            Spacer(Modifier.width(8.dp))
            JournalChip("Add", selected = draft.isNotBlank()) {
                val t = draft.trim()
                if (t.isNotEmpty()) {
                    onAddCustom(t, if (numeric) JournalKind.Numeric(null) else JournalKind.Bool, group)
                    draft = ""
                }
            }
        }
        Box {
            Text(uiString(R.string.l10n_journal_log_group_group_title_1f88621e, group.title), style = NoopType.footnote, color = Palette.textSecondary,
                modifier = Modifier.clickable { groupMenu = true })
            androidx.compose.material3.DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                JournalGroup.displayOrder.forEach { g ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(g.title) },
                        onClick = { groupMenu = false; group = g },
                    )
                }
            }
        }
    }
}

@Composable
private fun JournalDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(1.dp)
            .background(Palette.hairline),
    )
}

/** A pill chip, filled with the accent when selected, hairline-bordered otherwise. Shared by the
 *  day toggle, the yes/no answers, and the "Add" action so they read identically. */
@Composable
private fun JournalChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        label,
        style = NoopType.caption,
        color = if (selected) Palette.surfaceBase else Palette.textSecondary,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Palette.textPrimary else Palette.surfaceInset)
            .border(1.dp, if (selected) Palette.textPrimary else Palette.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** Edit-mode remove control: "Delete" for a custom question, "Hide" for a built-in one. Red-tinted
 *  text chip so it reads as removal; the label is self-describing for accessibility. */
@Composable
private fun JournalRemoveButton(isCustom: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        if (isCustom) "Delete" else "Hide",
        style = NoopType.caption,
        color = Palette.statusCritical,
        modifier = Modifier
            .clip(shape)
            .background(Palette.surfaceInset)
            .border(1.dp, Palette.statusCritical.copy(alpha = 0.5f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun journalFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Palette.textPrimary,
    unfocusedTextColor = Palette.textPrimary,
    disabledTextColor = Palette.textTertiary,
    cursorColor = Palette.accent,
    focusedBorderColor = Palette.accent,
    unfocusedBorderColor = Palette.hairline,
    disabledBorderColor = Palette.hairline,
    focusedContainerColor = Palette.surfaceInset,
    unfocusedContainerColor = Palette.surfaceInset,
    disabledContainerColor = Palette.surfaceInset,
)

// MARK: - Habit tiles (the everyday logging view)

/** "Did you drink any alcohol?" → "Drink any alcohol". Display only; the stored key is untouched. */
internal fun journalTileLabel(question: String): String {
    var s = question.trim().removeSuffix("?").trim()
    for (prefix in listOf("Did you ", "Do you ", "Were you ", "Was your ", "Was ", "Have you ", "Are you ")) {
        if (s.startsWith(prefix, ignoreCase = true)) { s = s.substring(prefix.length); break }
    }
    return s.replaceFirstChar { it.uppercase() }
}

/** The 8-day picker as a compact strip: weekday over date, the selected day a white pill. */
@Composable
private fun JournalWeekStrip(dayOffset: Long, onDayOffset: (Long) -> Unit) {
    val today = LocalDate.now()
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        for (off in JOURNAL_BACKFILL_DAYS.toLong() downTo -1L) {
            val date = today.minusDays(off)
            val on = off == dayOffset
            val shape = RoundedCornerShape(16.dp)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (on) Palette.textPrimary else Palette.surfaceRaised)
                    .border(1.dp, if (on) Palette.textPrimary else Palette.hairline, shape)
                    .clickable { onDayOffset(off) }
                    .padding(vertical = 8.dp),
            ) {
                Text(
                    when (off) { 0L -> "TODAY"; -1L -> "NEXT"; else -> date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()).uppercase() }
                        .take(5),
                    style = NoopType.footnote.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
                    color = if (on) Palette.surfaceBase else Palette.textTertiary,
                    maxLines = 1,
                )
                Text(
                    date.dayOfMonth.toString(),
                    style = NoopType.number(18f),
                    color = if (on) Palette.surfaceBase else Palette.textPrimary,
                )
            }
        }
    }
}

/** Progress + compact icon tiles (three per row). Tap a yes/no tile to cycle: not logged → Yes → No → not logged. */
@Composable
private fun JournalTilesBody(
    items: List<JournalCatalogItem>,
    answers: Map<String, Boolean>,
    numericAnswers: Map<String, Double>,
    dayOffset: Long,
    onAnswer: (String, Boolean) -> Unit,
    onNumeric: (String, Double) -> Unit,
    onClear: (String) -> Unit,
    suggestions: List<JournalSuggestion> = emptyList(),
    onAdopt: (JournalSuggestion) -> Unit = {},
    onAddCustom: (String, JournalKind, JournalGroup) -> Unit = { _, _, _ -> },
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val visible = items.filter { !it.hidden }
    var adding by remember { mutableStateOf(false) }
    if (adding) {
        JournalAddHabitDialog(
            suggestions = suggestions,
            onAdopt = onAdopt,
            onAddCustom = onAddCustom,
            onDismiss = { adding = false },
        )
    }
    if (visible.isEmpty()) {
        JournalEmptyHabits(suggestions = suggestions, onAdopt = onAdopt, onNew = { adding = true })
        return
    }
    val logged = visible.count { answers.containsKey(it.canonical) || numericAnswers.containsKey(it.canonical) }
    val progress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (visible.isEmpty()) 0f else logged.toFloat() / visible.size,
        animationSpec = androidx.compose.animation.core.tween(500),
        label = "journalProgress",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("$logged", style = NoopType.number(34f), color = Palette.textPrimary)
            Text(" / ${visible.size} logged", style = NoopType.body, color = Palette.textSecondary,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.weight(1f))
            Text(
                if (dayOffset == -1L) "for tomorrow" else "about last night & day",
                style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.padding(top = 10.dp),
            )
        }
        val accent = Palette.accent
        val track = Palette.hairlineStrong
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            with(DotMatrix) { dotBand(progress.toDouble(), accent, track) }
        }
        JournalGroup.displayOrder.forEach { group ->
            val groupItems = visible.filter { it.group == group }.sortedWith(compareBy({ it.sortIndex }, { it.display }))
            if (groupItems.isEmpty()) return@forEach
            Text(group.title.uppercase(), style = NoopType.overline, color = Palette.textTertiary,
                modifier = Modifier.padding(top = 6.dp))
            val (numeric, bool) = groupItems.partition { it.kind.isNumeric }
            bool.chunked(JOURNAL_TILE_COLUMNS).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    for (item in row) {
                        val state = answers[item.canonical]
                        JournalHabitTile(
                            label = journalTileLabel(item.display),
                            icon = journalTileIcon(item.canonical + " " + item.display),
                            state = state,
                            modifier = Modifier.weight(1f),
                        ) {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            when (state) {
                                null -> onAnswer(item.canonical, true)
                                true -> onAnswer(item.canonical, false)
                                false -> onClear(item.canonical)
                            }
                        }
                    }
                    repeat(JOURNAL_TILE_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            numeric.forEach { item ->
                val shape = RoundedCornerShape(16.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(shape).background(Palette.surfaceRaised)
                        .border(1.dp, Palette.hairline, shape).padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    androidx.compose.material3.Icon(
                        journalTileIcon(item.canonical + " " + item.display), contentDescription = null,
                        tint = Palette.textTertiary, modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(journalTileLabel(item.display), style = NoopType.body, color = Palette.textPrimary,
                        modifier = Modifier.weight(1f))
                    JournalNumericField(
                        item = item,
                        value = numericAnswers[item.canonical],
                        onCommit = { onNumeric(item.canonical, it) },
                        onClear = { onClear(item.canonical) },
                    )
                }
            }
        }
        JournalAddHabitTile { adding = true }
        Text("Tap once for Yes, again for No, a third time to clear. Edit renames, regroups or removes habits.",
            style = NoopType.footnote, color = Palette.textTertiary)
    }
}

internal const val JOURNAL_TILE_COLUMNS = 3

/** Icon for a journal habit, matched on keywords in its question (display only). */
internal fun journalTileIconKey(text: String): String {
    val s = text.lowercase()
    fun word(w: String) = Regex("\\b" + w + "\\b").containsMatchIn(s)
    return when {
        "alcohol" in s || "drink" in s && "water" !in s -> "alcohol"
        "caffeine" in s || "coffee" in s -> "caffeine"
        "wim hof" in s || "breath" in s -> "breath"
        "cold" in s || word("ice") -> "cold"
        "sauna" in s || "hot tub" in s -> "sauna"
        word("read") -> "read"
        "screen" in s || "phone" in s -> "screen"
        "meditat" in s -> "meditate"
        "stress" in s -> "stress"
        "sick" in s || "ill" in s -> "sick"
        "magnesium" in s || "supplement" in s || "vitamin" in s || "melatonin" in s -> "supplement"
        "share" in s && "bed" in s -> "bed"
        "eat" in s || "food" in s || "meal" in s || "fasting" in s -> "food"
        "commut" in s -> "commute"
        "water" in s || "hydrat" in s -> "water"
        "exercise" in s || "workout" in s || "train" in s -> "workout"
        "sun" in s || "outside" in s -> "sun"
        else -> "other"
    }
}

private fun journalTileIcon(text: String): androidx.compose.ui.graphics.vector.ImageVector {
    val i = androidx.compose.material.icons.Icons.Outlined
    return when (journalTileIconKey(text)) {
        "alcohol" -> i.LocalBar
        "caffeine" -> i.LocalCafe
        "breath" -> i.Air
        "cold" -> i.AcUnit
        "sauna" -> i.HotTub
        "screen" -> i.PhoneAndroid
        "read" -> i.MenuBook
        "meditate" -> i.SelfImprovement
        "stress" -> i.SentimentDissatisfied
        "sick" -> i.Sick
        "supplement" -> i.Medication
        "bed" -> i.KingBed
        "food" -> i.Restaurant
        "commute" -> i.DirectionsCar
        "water" -> i.WaterDrop
        "workout" -> i.FitnessCenter
        "sun" -> i.WbSunny
        else -> i.CheckCircle
    }
}

/** One compact habit tile: icon + state, two-line label. Accent outline for Yes, struck-through for No. */
@Composable
private fun JournalHabitTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    state: Boolean?,
    modifier: Modifier,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val accent = DotMatrix.AURORA[0] // Boop: Aurora green for Yes, whatever the accent theme
    val border by androidx.compose.animation.animateColorAsState(
        when (state) { true -> accent; false -> Palette.hairlineStrong; null -> Palette.hairline },
        androidx.compose.animation.core.tween(250), label = "tileBorder",
    )
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (state == true) accent.copy(alpha = 0.10f) else Palette.surfaceRaised)
            .border(1.dp, border, shape)
            .clickable(onClick = onTap)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            androidx.compose.material3.Icon(
                icon, contentDescription = null,
                tint = when (state) { true -> accent; false -> Palette.textTertiary; null -> Palette.textSecondary },
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                when (state) { true -> "YES"; false -> "NO"; null -> "" },
                style = NoopType.overline.copy(fontSize = 9.sp),
                color = if (state == true) accent else Palette.textTertiary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            style = NoopType.footnote.copy(
                textDecoration = if (state == false) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
            ),
            color = if (state == false) Palette.textTertiary else Palette.textPrimary,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.height(34.dp),
        )
    }
}

// MARK: - Reflect (written prompts, Boop)

/** Written reflections for the chosen day ("What did you learn today?" and friends), plus recent learnings. */
@Composable
private fun JournalReflectSection(dayOffset: Long) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val date = LocalDate.now().minusDays(dayOffset)
    val day = date.toString()
    var seq by remember { mutableStateOf(0) }
    var showAll by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
        Overline("Reflect")
        Text(
            when (dayOffset) { 0L -> "Your day in words"; 1L -> "Yesterday in words"; -1L -> "Tomorrow, in advance"; else -> date.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMM")) },
            style = NoopType.title2, color = Palette.textPrimary,
        )
        val prompts = com.noop.data.ReflectionStore.Prompt.values().toList()
        val entry = remember(day, seq) { com.noop.data.ReflectionStore.forDay(ctx, day) }
        val shown = if (showAll) prompts else prompts.filter { it == com.noop.data.ReflectionStore.Prompt.LEARNED || entry.text(it).isNotBlank() }
        shown.forEach { p ->
            JournalReflectField(day = day, prompt = p, initial = entry.text(p)) { seq++ }
        }
        if (!showAll && shown.size < prompts.size) {
            Text(
                "+  More prompts: what went well, gratitude, notes",
                style = NoopType.footnote, color = DotMatrix.AURORA[1],
                modifier = Modifier.clickable { showAll = true }.padding(vertical = 4.dp),
            )
        }
        val recent = remember(seq) {
            com.noop.data.ReflectionStore.recent(ctx, 30)
                .filter { it.day != day && it.text(com.noop.data.ReflectionStore.Prompt.LEARNED).isNotBlank() }
                .take(5)
        }
        if (recent.isNotEmpty()) {
            Text("RECENT LEARNINGS", style = NoopType.overline, color = Palette.textTertiary,
                modifier = Modifier.padding(top = 6.dp))
            recent.forEach { e ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(
                        runCatching { LocalDate.parse(e.day).format(java.time.format.DateTimeFormatter.ofPattern("d MMM")) }.getOrDefault(e.day),
                        style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.width(52.dp),
                    )
                    Text(e.text(com.noop.data.ReflectionStore.Prompt.LEARNED), style = NoopType.footnote,
                        color = Palette.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun JournalReflectField(
    day: String,
    prompt: com.noop.data.ReflectionStore.Prompt,
    initial: String,
    onSaved: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var text by remember(day, prompt) { mutableStateOf(initial) }
    // Save shortly after typing stops, so every keystroke doesn't rewrite the store.
    LaunchedEffect(day, prompt, text) {
        if (text == initial) return@LaunchedEffect
        kotlinx.coroutines.delay(600)
        com.noop.data.ReflectionStore.save(ctx, day, prompt, text)
        onSaved()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(com.noop.data.ReflectionStore.MAX_LENGTH) },
        label = { Text(prompt.label) },
        placeholder = { Text(prompt.hint, color = Palette.textTertiary) },
        textStyle = NoopType.body,
        minLines = 2,
        maxLines = 6,
        shape = RoundedCornerShape(16.dp),
        colors = journalFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

// MARK: - Add habit (Boop)

/** The dashed "+ Add habit" tile under the grid. */
@Composable
private fun JournalAddHabitTile(onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, DotMatrix.AURORA[1].copy(alpha = 0.55f), shape)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
    ) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Outlined.AddCircleOutline, contentDescription = null,
            tint = DotMatrix.AURORA[1], modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Add habit", style = NoopType.body, color = DotMatrix.AURORA[1])
    }
}

/** Shown when the wearer has no habits yet: a short invitation plus one-tap picks. */
@Composable
private fun JournalEmptyHabits(
    suggestions: List<JournalSuggestion>,
    onAdopt: (JournalSuggestion) -> Unit,
    onNew: () -> Unit,
) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("What do you want to track?", style = NoopType.title2, color = Palette.textPrimary)
            Text(
                "Pick a few habits to log each day. Boop then shows how each one moves your Charge, HRV and sleep.",
                style = NoopType.footnote, color = Palette.textSecondary,
            )
            JournalSuggestionChips(suggestions.take(12), onAdopt)
            NoopButton(text = "New habit", leadingIcon = androidx.compose.material.icons.Icons.Outlined.Add, onClick = onNew)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun JournalSuggestionChips(suggestions: List<JournalSuggestion>, onAdopt: (JournalSuggestion) -> Unit) {
    if (suggestions.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        suggestions.forEach { s ->
            val shape = RoundedCornerShape(50)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(shape)
                    .background(Palette.surfaceRaised)
                    .border(1.dp, Palette.hairline, shape)
                    .clickable { onAdopt(s) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                androidx.compose.material3.Icon(
                    journalTileIcon(s.canonical + " " + s.label), contentDescription = null,
                    tint = Palette.textSecondary, modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(s.label, style = NoopType.footnote, color = Palette.textPrimary)
            }
        }
    }
}

/** The Add-habit sheet: type a name (Yes/No or Number, with a group) or tap a suggestion. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun JournalAddHabitDialog(
    suggestions: List<JournalSuggestion>,
    onAdopt: (JournalSuggestion) -> Unit,
    onAddCustom: (String, JournalKind, JournalGroup) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var numeric by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf(JournalGroup.Other) }
    var added by remember { mutableStateOf(0) }
    fun addTyped() {
        val t = name.trim()
        if (t.isEmpty()) return
        onAddCustom(t, if (numeric) JournalKind.Numeric(null) else JournalKind.Bool, group)
        name = ""; added++
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text("Add habit", style = NoopType.title2, color = Palette.textPrimary) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    placeholder = { Text("e.g. Cold plunge, Stretching, Water", color = Palette.textTertiary) },
                    singleLine = true,
                    textStyle = NoopType.body,
                    colors = journalFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { addTyped() }),
                    // The add button lives in the field itself: the dialog's own buttons sit under the keyboard.
                    trailingIcon = {
                        if (name.isNotBlank()) androidx.compose.material3.IconButton(onClick = { addTyped() }) {
                            androidx.compose.material3.Icon(
                                androidx.compose.material.icons.Icons.Outlined.AddCircle, contentDescription = "Add habit",
                                tint = DotMatrix.AURORA[0],
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JournalChip("Yes / No", selected = !numeric) { numeric = false }
                    JournalChip("Number", selected = numeric) { numeric = true }
                }
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JournalGroup.displayOrder.forEach { g ->
                        JournalChip(g.title, selected = g == group) { group = g }
                    }
                }
                if (suggestions.isNotEmpty()) {
                    Text("QUICK PICKS", style = NoopType.overline, color = Palette.textTertiary,
                        modifier = Modifier.padding(top = 4.dp))
                    JournalSuggestionChips(suggestions) { onAdopt(it); added++ }
                }
                if (added > 0) {
                    Text("Added $added. Add more, or tap Done.", style = NoopType.footnote, color = DotMatrix.AURORA[0])
                }
            }
        },
        confirmButton = {
            Text(
                if (name.isNotBlank()) "Add" else "Done",
                style = NoopType.body, color = DotMatrix.AURORA[1],
                modifier = Modifier.clickable { if (name.isNotBlank()) addTyped() else onDismiss() }.padding(8.dp),
            )
        },
        dismissButton = {
            if (name.isNotBlank()) Text("Close", style = NoopType.body, color = Palette.textSecondary,
                modifier = Modifier.clickable { onDismiss() }.padding(8.dp))
        },
    )
}
