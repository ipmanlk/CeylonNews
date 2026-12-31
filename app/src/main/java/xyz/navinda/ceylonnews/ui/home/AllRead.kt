package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

/** The empty feed while Hide read is on: everything cached is already read. */
@Composable
internal fun AllRead(onShowRead: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.home_all_read_title),
            icon = PhosphorIcons.newspaperClipping,
            subMessage = stringResource(R.string.home_all_read_body),
            actionLabel = stringResource(R.string.home_show_read),
            onAction = onShowRead
        )
    }
}
