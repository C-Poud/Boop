package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Redesign: the More page lists only the hubs, and each hub carries a row of link pills to the screens
 * that were folded into it (Health → Vital Signs, Blood pressure, Lab Book, Hydration; Stress → Breathe;
 * …). Nothing is deleted: every screen keeps its route and stays one tap away from its hub.
 *
 * [HubNav.navigate] is set by AppRoot to a push on its NavController, so hub screens need no new
 * parameters threaded through every call site.
 */
internal object HubNav {
    @Volatile var navigate: (String) -> Unit = {}
    /** Swap the current screen for a sibling tab (replaces, so Back leaves the hub rather than the tab). */
    @Volatile var switchTo: (String) -> Unit = {}
    /** Boop: go back one screen (to Today when there is nothing behind). */
    @Volatile var back: () -> Unit = {}
    /** Boop: true on any screen that is not one of the bottom-bar tabs, so it shows a back arrow. */
    @Volatile var canGoBack: () -> Boolean = { false }
}

/** The round back arrow at the top left of a screen reached from another one. */
@Composable
internal fun ScreenBackButton() {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(top = 2.dp)
            .size(40.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Palette.surfaceRaised)
            .border(1.dp, Palette.hairline, androidx.compose.foundation.shape.CircleShape)
            .clickable(role = Role.Button, onClickLabel = "Back") { HubNav.back() },
    ) {
        Icon(
            androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Back",
            tint = Palette.textPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** The hub tab sets: each hub's screens read as one screen with a segmented switcher on top. */
internal object HubTabSets {
    val health = listOf(Destination.Health to "Vitals", Destination.Weight to "Weight", Destination.Skin to "Skin", Destination.BloodPressure to "BP", Destination.LabBook to "Lab")
    val stress = listOf(Destination.Stress to "Stress", Destination.Breathe to "Breathe")
    val live = listOf(Destination.Live to "Live", Destination.Intervals to "Intervals")
}

/** A segmented switcher between the screens of one hub; [current] is the screen showing it. */
@Composable
internal fun HubTabs(current: Destination, tabs: List<Pair<Destination, String>>) {
    SegmentedPillControl(
        items = tabs.map { it.first },
        selection = current,
        label = { d -> tabs.firstOrNull { it.first == d }?.second ?: "" },
        onSelect = { if (it != current) HubNav.switchTo(it.route) },
        adaptsToAvailableWidth = true,
    )
}

@Composable
internal fun HubLinks(destinations: List<Destination>, modifier: Modifier = Modifier) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        for (d in destinations) {
            val shape = RoundedCornerShape(50)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(shape)
                    .background(Palette.surfaceRaised)
                    .border(1.dp, Palette.hairline, shape)
                    .clickable(role = Role.Button) { HubNav.navigate(d.route) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Icon(d.icon, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    stringResource(d.titleRes),
                    style = NoopType.caption.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp),
                    color = Palette.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Redesign v3: the same hub links as a labelled list (one card of rows with a short hint on the right),
 * for screens whose mock-up shows them as a section rather than pills, e.g. Devices' "Backup & data".
 */
@Composable
internal fun HubLinkRows(label: String, destinations: List<Destination>, hint: (Destination) -> String? = { null }) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label.uppercase(),
            style = NoopType.overline.copy(fontSize = 11.sp, letterSpacing = 2.2.sp),
            color = Palette.textSecondary,
            modifier = Modifier.padding(start = 4.dp),
        )
        NoopCard(padding = 0.dp) {
            Column {
                destinations.forEachIndexed { i, d ->
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 50.dp).height(1.dp).background(Palette.hairline))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { HubNav.navigate(d.route) }
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                    ) {
                        Icon(d.icon, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(stringResource(d.titleRes), style = NoopType.body.copy(fontSize = 15.sp),
                            color = Palette.textPrimary, modifier = Modifier.weight(1f))
                        hint(d)?.let { Text(it, style = NoopType.footnote, color = Palette.textTertiary, maxLines = 1) }
                    }
                }
            }
        }
    }
}