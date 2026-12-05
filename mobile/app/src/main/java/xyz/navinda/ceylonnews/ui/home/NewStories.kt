package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * Watches the feed for rows that appeared above where the reader is looking. It
 * remembers the top row while the reader is at the top, and counts how many rows
 * were inserted above it once a refresh adds newer items.
 */
class NewStoriesTracker {
    private var baselineTopId: String? = null
    private var lastTopId: String? = null

    var count: Int = 0
        private set

    val visible: Boolean get() = count > 0

    /**
     * Recomputes the count from the current top row and scroll position. The
     * row search runs only when the top row actually changed, so ordinary
     * scrolling does not walk the snapshot on every first-visible change.
     */
    fun onSnapshot(
        topId: String?,
        firstVisibleIndex: Int,
        indexOfId: (String) -> Int,
        isLiveRow: (Int) -> Boolean = { true }
    ) {
        if (firstVisibleIndex == 0) {
            baselineTopId = topId
            lastTopId = topId
            count = 0
            return
        }
        val baseline = baselineTopId ?: return
        if (topId == null || topId == baseline || topId == lastTopId) return

        // The old top row's new position is the number of rows inserted above it.
        lastTopId = topId
        val baselineIndex = indexOfId(baseline).coerceAtLeast(0)
        count = (0 until baselineIndex).count(isLiveRow)
    }

    /** Clears the count once the reader has seen the new rows. */
    fun clear() {
        count = 0
    }
}

/** The pill that offers a jump back to the newly arrived rows. */
@Composable
fun NewStoriesPill(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    Row(
        modifier = modifier
            .testTag("newStories.pill")
            .cnShadow(CnShadows.md, CnShape.full)
            .clip(CnShape.full)
            .background(palette.textMain)
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 0.98f)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
    ) {
        CnIcon(
            icon = PhosphorIcons.arrowUp,
            contentDescription = null,
            modifier = Modifier.testTag("newStories.icon"),
            size = 20.dp,
            tint = palette.card
        )
        CnText(
            text = pluralStringResource(R.plurals.home_new_stories, count, count),
            modifier = Modifier.testTag("newStories.label"),
            style = CnType.pill,
            color = palette.card
        )
    }
}
