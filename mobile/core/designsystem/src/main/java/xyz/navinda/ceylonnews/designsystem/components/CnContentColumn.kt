package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

/**
 * Holds a page's content in the centred column the stylesheet uses: never wider
 * than [CnSpacing.containerMaxWidth], and centred while the screen is wider.
 * The content keeps its own side padding inside the column. A glass header is
 * placed beside this column rather than inside it, so its background still
 * spans the whole screen.
 */
@Composable
fun CnContentColumn(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(
            modifier = Modifier
                .widthIn(max = CnSpacing.containerMaxWidth)
                .fillMaxSize(),
            content = content
        )
    }
}
