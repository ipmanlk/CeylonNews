package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.components.CnSkeletonBox
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

/** The first-load placeholder that mirrors the front-page package. */
@Composable
fun HomeSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = CnSpacing.containerPadding)) {
            CnSkeletonBox(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
                shape = CnShape.sm
            )
            Spacer(modifier = Modifier.height(12.dp))
            CnSkeletonBox(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .height(24.dp),
                shape = CnShape.skeletonBar
            )
            Spacer(modifier = Modifier.height(8.dp))
            CnSkeletonBox(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(24.dp),
                shape = CnShape.skeletonBar
            )
            Spacer(modifier = Modifier.height(10.dp))
            CnSkeletonBox(
                modifier = Modifier
                    .width(136.dp)
                    .height(12.dp),
                shape = CnShape.skeletonBar
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        repeat(3) {
            LatestStoryPlaceholder(dense = false)
        }
    }
}
