package xyz.navinda.ceylonnews.designsystem

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.designsystem.components.CnNavItem
import xyz.navinda.ceylonnews.designsystem.components.CnNavRail
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons

/**
 * The accessibility contract of the rail: every destination is a tab, exactly
 * the active one reads as selected, and each one carries a click action. This
 * is what TalkBack and the accessibility scanner read, checked here because a
 * scanner cannot run without a screen reader service on the device.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CnNavSemanticsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a badged destination carries its dot and an unbadged one does not`() {
        composeRule.setContent {
            androidx.compose.foundation.layout.Row {
                xyz.navinda.ceylonnews.designsystem.components.CnNavItem(
                    item = CnNavItem(PhosphorIcons.house, "Home"),
                    active = false,
                    onClick = {},
                    showBadge = true
                )
                xyz.navinda.ceylonnews.designsystem.components.CnNavItem(
                    item = CnNavItem(PhosphorIcons.magnifyingGlass, "Search"),
                    active = false,
                    onClick = {},
                    showBadge = false
                )
            }
        }

        val badges = composeRule.onAllNodesWithTag("navItem.badge", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals(1, badges.size)
    }

    @Test
    fun `rail destinations are tabs and only the active one is selected`() {
        val items = listOf(
            CnNavItem(PhosphorIcons.house, "Home"),
            CnNavItem(PhosphorIcons.magnifyingGlass, "Search"),
            CnNavItem(PhosphorIcons.bookmarkSimple, "Saved"),
            CnNavItem(PhosphorIcons.gear, "Settings")
        )
        composeRule.setContent {
            CnNavRail(items = items, activeIndex = 1, onSelect = {})
        }

        val tabs = tabsIn(composeRule.onRoot().fetchSemanticsNode())
        assertEquals(items.size, tabs.size)
        tabs.forEachIndexed { index, node ->
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(
                "tab $index selected",
                index == 1,
                node.config.getOrNull(SemanticsProperties.Selected) == true
            )
            assertNotNull("tab $index click", node.config.getOrNull(SemanticsActions.OnClick))
        }
    }

    private fun tabsIn(node: SemanticsNode): List<SemanticsNode> {
        val own = listOf(node).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
        return own + node.children.flatMap { tabsIn(it) }
    }
}
