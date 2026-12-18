package com.noop.ui

import android.content.Context
import androidx.annotation.StringRes
import com.noop.R

// MARK: - Reorderable Today sections (#today-layout)
//
// The Today screen's sections — the Charge/Effort/Rest hero, the Start-session entry, Synthesis, Key
// Metrics, Workouts, Heart Rate, Recovery Vitals, Your Cards — rendered in one fixed order. This lets the
// user REORDER or HIDE them, with the default being the original order so nothing changes for anyone who
// never customizes Today. Display-only — no metric is computed or stored differently; this only decides
// which already-built sections render and in what sequence.
//
// Stored as a single comma-joined string of section keys in SharedPreferences ("today.sectionOrder"), the
// same mechanism KeyMetricPrefs/DashboardCards use. Mirrors the macOS TodayLayoutPrefs.swift +
// @AppStorage("today.sectionOrder"). Every known section stays in the order registry: unknown tokens are
// dropped, and missing known sections are inserted at their default positions. Explicit reversible
// visibility lives separately in "today.hiddenSections", byte-identical to the Apple-platform key.

/**
 * One reorderable Today section. The [raw] is the stable persisted identifier — keep it byte-identical to
 * the macOS `TodaySection` enum so a backup/restore reads the same layout on either OS.
 */
enum class TodaySection(val raw: String, @StringRes val titleRes: Int) {
    HERO("hero", R.string.today_section_hero),
    LIVE_SESSION("liveSession", R.string.today_section_live_session),
    SYNTHESIS("synthesis", R.string.today_section_synthesis),
    KEY_METRICS("keyMetrics", R.string.today_section_key_metrics),
    WORKOUTS("workouts", R.string.today_section_workouts),
    HEART_RATE("heartRate", R.string.today_section_heart_rate),
    RECOVERY_VITALS("recoveryVitals", R.string.today_section_recovery_vitals),
    /** Boop: last night's sleep card (the Sleep screen's Rest hero), its own section so it can be moved or hidden. */
    SLEEP("sleep", R.string.today_section_sleep),
    YOUR_CARDS("yourCards", R.string.today_section_your_cards),
    MENSTRUAL_CYCLE("menstrualCycle", R.string.today_section_menstrual_cycle),
    JOURNAL("journal", R.string.today_section_journal),

    /** Cards hosted from the Trends / Sleep tabs (#today-hosted-cards). Renders the [HostedCardPrefs]
     *  selection in order; empty (and effectively invisible) until the user adds a card in Customise.
     *  Appended LAST so [decodeOrder]'s back-fill lands it predictably for existing saved orders. */
    ADDED_CARDS("addedCards", R.string.today_section_added_cards);

    companion object {
        fun fromRaw(raw: String?): TodaySection? = entries.firstOrNull { it.raw == raw }

        /** The original, hard-coded section order — the default when the layout isn't customised. The
         *  journal widget (#656) is last by default, where it was first added, above the data-sources card. */
        val defaultOrder: List<TodaySection> = listOf(
            HERO, LIVE_SESSION, SYNTHESIS, KEY_METRICS, WORKOUTS, HEART_RATE, RECOVERY_VITALS, SLEEP, YOUR_CARDS,
            MENSTRUAL_CYCLE, JOURNAL, ADDED_CARDS,
        )
    }
}

/**
 * Display-only persistence for the Today section order and explicit hidden set. Every known section remains
 * in the order registry, while visibility is stored separately so hiding stays reversible.
 * SharedPreferences isn't reactive, so Today reads this into remembered state and refreshes it after save.
 * Mirrors the Apple-platform TodayLayoutPrefs.
 */
object TodayLayoutPrefs {
    private const val KEY_ORDER = "today.sectionOrder"
    private const val KEY_HIDDEN = "today.hiddenSections"
    private const val KEY_LEAN_SEEDED = "today.leanSeeded"
    private const val KEY_LEAN_SEEDED_V2 = "today.leanSeeded.v2"
    private const val KEY_LAYOUT_SEEDED_V3 = "today.layoutSeeded.v3"

    /** Redesign v3 order: the mock-up's stack (hero, read-out, vitals, heart rate, BP + Journal tiles)
     *  first, then everything else in its default order. */
    internal val redesignOrder: List<TodaySection> =
        listOf(TodaySection.HERO, TodaySection.SYNTHESIS, TodaySection.RECOVERY_VITALS, TodaySection.SLEEP,
            TodaySection.HEART_RATE, TodaySection.JOURNAL) + TodaySection.defaultOrder.filterNot {
            it in setOf(TodaySection.HERO, TodaySection.SYNTHESIS, TodaySection.RECOVERY_VITALS, TodaySection.SLEEP,
                TodaySection.HEART_RATE, TodaySection.JOURNAL)
        }

    /** Sections the v3 redesign hides by default. Each is one tap away in Customise. */
    internal val redesignHidden: List<TodaySection> = listOf(TodaySection.WORKOUTS, TodaySection.YOUR_CARDS)

    /** One-time redesign seed: apply the mock-up order and hide the sections it leaves out. A wearer who
     *  rearranges afterwards keeps their own layout, because the seed never runs twice. */
    private fun seedRedesignV3(context: Context) {
        val prefs = NoopPrefs.of(context)
        if (prefs.getBoolean(KEY_LAYOUT_SEEDED_V3, false)) return
        val hidden = decodeHidden(prefs.getString(KEY_HIDDEN, null))
        prefs.edit()
            .putBoolean(KEY_LAYOUT_SEEDED_V3, true)
            .putString(KEY_ORDER, encode(redesignOrder))
            .putString(KEY_HIDDEN, encodeHidden((hidden + redesignHidden).distinct()))
            .apply()
    }

    /** Every known section in display order (saved order first, then any newly-added section appended). */
    fun order(context: Context): List<TodaySection> {
        seedRedesignV3(context)
        placeSleepOnce(context)
        return decodeOrder(NoopPrefs.of(context).getString(KEY_ORDER, null))
    }

    private const val KEY_SLEEP_PLACED = "today.sleepPlaced"

    /** Boop, one time: a saved layout from before the Sleep section gets it right after Recovery Vitals
     *  (where the card used to live), not wherever the generic back-fill would land it. */
    private fun placeSleepOnce(context: Context) {
        val prefs = NoopPrefs.of(context)
        if (prefs.getBoolean(KEY_SLEEP_PLACED, false)) return
        val raw = prefs.getString(KEY_ORDER, null)
        val edit = prefs.edit().putBoolean(KEY_SLEEP_PLACED, true)
        if (raw != null && !raw.split(",").contains(TodaySection.SLEEP.raw)) {
            edit.putString(KEY_ORDER, encode(withSleepAfterVitals(decodeOrder(raw))))
        }
        edit.apply()
    }

    /** [order] with [TodaySection.SLEEP] moved to just after [TodaySection.RECOVERY_VITALS]. */
    internal fun withSleepAfterVitals(order: List<TodaySection>): List<TodaySection> {
        val rest = order.filterNot { it == TodaySection.SLEEP }
        val i = rest.indexOf(TodaySection.RECOVERY_VITALS)
        return if (i < 0) rest + TodaySection.SLEEP
        else rest.subList(0, i + 1) + TodaySection.SLEEP + rest.subList(i + 1, rest.size)
    }

    /** Persist the section order. */
    fun setOrder(context: Context, sections: List<TodaySection>) {
        NoopPrefs.of(context).edit().putString(KEY_ORDER, encode(sections)).apply()
    }

    /** The explicitly hidden sections in their editor order. Empty/unset means every section is visible. */
    fun hidden(context: Context): List<TodaySection> {
        val prefs = NoopPrefs.of(context)
        // Lean Today (one time): the Key Metrics tile grid repeats the Charge/Effort/Rest hero and the
        // Recovery Vitals, so it starts hidden. It stays one tap away in Customise, and a user who shows it
        // again keeps it, because the seed never runs twice.
        if (!prefs.getBoolean(KEY_LEAN_SEEDED, false)) {
            val current = decodeHidden(prefs.getString(KEY_HIDDEN, null))
            prefs.edit()
                .putBoolean(KEY_LEAN_SEEDED, true)
                .putString(KEY_HIDDEN, encodeHidden((current + TodaySection.KEY_METRICS).distinct()))
                .apply()
        }
        // Redesign (one time, v2): the beta "Start session" card leaves the default Today too; it lives
        // on the Live hub. Same rule: shown again in Customise, it stays shown.
        if (!prefs.getBoolean(KEY_LEAN_SEEDED_V2, false)) {
            val current = decodeHidden(prefs.getString(KEY_HIDDEN, null))
            prefs.edit()
                .putBoolean(KEY_LEAN_SEEDED_V2, true)
                .putString(KEY_HIDDEN, encodeHidden((current + TodaySection.LIVE_SESSION).distinct()))
                .apply()
        }
        seedRedesignV3(context)
        return decodeHidden(prefs.getString(KEY_HIDDEN, null))
    }

    /** Persist the explicit reversible hidden list. */
    fun setHidden(context: Context, sections: List<TodaySection>) {
        NoopPrefs.of(context).edit().putString(KEY_HIDDEN, encodeHidden(sections)).apply()
    }

    /** Encode an ordered list of sections into the stored comma-joined string. */
    fun encode(sections: List<TodaySection>): String = sections.joinToString(",") { it.raw }

    fun encodeHidden(sections: List<TodaySection>): String = sections.joinToString(",") { it.raw }

    /**
     * Decode the stored string into the FULL ordered section list. An empty/unset string yields the
     * default order. Unknown tokens are ignored, duplicates collapsed, and any known section missing from
     * the saved order is INSERTED at its default-order position relative to the saved sections (before the
     * first saved section that follows it in the default order; appended when none does) — so every
     * section always renders, and one added in a later app version surfaces where users expect it instead
     * of teleporting to the bottom of an existing saved order (the hero joined the set after the first cut).
     */
    fun decodeOrder(raw: String?): List<TodaySection> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return TodaySection.defaultOrder
        val saved = ArrayList<TodaySection>()
        trimmed.split(",").forEach { token ->
            TodaySection.fromRaw(token.trim())?.let { if (it !in saved) saved.add(it) }
        }
        if (saved.isEmpty()) return TodaySection.defaultOrder
        // Iterate entries (not defaultOrder) so a future enum case accidentally left out of defaultOrder
        // can never be silently hidden; a section without a default index sorts after everything. Twin of
        // the Swift decodeOrder's degraded path; defaultOrder covering every entry is pinned by the tests.
        fun defIdx(s: TodaySection): Int =
            TodaySection.defaultOrder.indexOf(s).let { if (it == -1) TodaySection.defaultOrder.size else it }
        for (missing in TodaySection.entries) {
            if (missing in saved) continue
            val insertAt = saved.indexOfFirst { defIdx(it) > defIdx(missing) }
            if (insertAt == -1) saved.add(missing) else saved.add(insertAt, missing)
        }
        return saved
    }

    /**
     * Decode only explicitly hidden sections. Unknown tokens are ignored and duplicates collapsed. Missing
     * entries stay visible, so a section added by a future release automatically surfaces.
     */
    fun decodeHidden(raw: String?): List<TodaySection> {
        val hidden = LinkedHashSet<TodaySection>()
        raw?.split(",")?.forEach { token -> TodaySection.fromRaw(token.trim())?.let(hidden::add) }
        return hidden.toList()
    }

    /** The full saved order filtered by the explicit hidden set. */
    fun visibleOrder(orderRaw: String?, hiddenRaw: String?): List<TodaySection> {
        val hidden = decodeHidden(hiddenRaw).toSet()
        return decodeOrder(orderRaw).filterNot { it in hidden }
    }
}
