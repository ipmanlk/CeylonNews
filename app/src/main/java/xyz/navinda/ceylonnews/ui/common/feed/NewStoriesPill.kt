package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
            .semantics { liveRegion = LiveRegionMode.Polite }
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
            text = if (count > 99) {
                stringResource(R.string.home_new_stories_overflow)
            } else {
                pluralStringResource(R.plurals.home_new_stories, count, count)
            },
            modifier = Modifier.testTag("newStories.label"),
            style = CnType.pill,
            color = palette.card
        )
    }
}
