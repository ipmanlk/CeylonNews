package xyz.navinda.ceylonnews.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

/** A wide screen still lays the page out in the browser's centred column. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1000dp-h800dp-xhdpi")
class CnContentColumnTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `content stops at the container width and centres`() {
        composeRule.setContent {
            CnTheme(darkTheme = false, blurEnabled = false) {
                CnContentColumn {
                    Box(modifier = Modifier.fillMaxSize().testTag("column-content"))
                }
            }
        }
        val bounds = composeRule.onNodeWithTag("column-content").getUnclippedBoundsInRoot()
        assertEquals(CnSpacing.containerMaxWidth.value, bounds.width.value, 0.01f)
        val screenWidth = 1000f
        val expectedLeft = (screenWidth - CnSpacing.containerMaxWidth.value) / 2f
        assertEquals(expectedLeft, bounds.left.value, 0.01f)
    }
}
