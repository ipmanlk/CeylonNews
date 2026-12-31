package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnSkeletonBox
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets

/** Everything the article screen can ask the app to do. */
data class ArticleActions(
    val onBack: () -> Unit,
    val onRetry: () -> Unit,
    val onToggleSaved: () -> Unit,
    val onShare: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onReadOriginal: (String) -> Unit,
    val onFontSizeChange: (ArticleFontSize) -> Unit,
    val onCopyLink: () -> Unit
)

@Composable
fun ArticleScreen(
    state: ArticleUiState,
    actions: ArticleActions,
    modifier: Modifier = Modifier,
    articleId: String = "",
    startFraction: Float? = null,
    onProgress: (Float?) -> Unit = {},
    showListen: Boolean = false,
    listenState: ListenState = ListenState.Idle,
    onListenPlay: () -> Unit = {},
    onListenPause: () -> Unit = {},
    onListenStop: () -> Unit = {}
) {
    when {
        state.notFound -> ArticleMessage(
            message = stringResource(R.string.article_unavailable),
            actionLabel = stringResource(R.string.article_go_back),
            onAction = actions.onBack,
            modifier = modifier
        )

        state.failed && state.article == null -> ArticleFailureEmpty(
            failure = state.failure,
            actions = actions,
            modifier = modifier
        )

        state.loading -> ArticleLoading(actions = actions, modifier = modifier)

        else -> Box(modifier = modifier.fillMaxSize()) {
            ArticleContent(
                state = state,
                actions = actions,
                now = remember { System.currentTimeMillis() },
                articleId = articleId,
                startFraction = startFraction,
                onProgress = onProgress
            )
            if (state.checking) {
                ArticleCheckingBadge(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            top = LocalCnInsets.current.articleButtonTop + 48.dp,
                            start = LocalCnInsets.current.articleButtonSide,
                            end = LocalCnInsets.current.articleButtonSide
                        )
                )
            }
            if (showListen) {
                ListenControls(
                    state = listenState,
                    onPlay = onListenPlay,
                    onPause = onListenPause,
                    onStop = onListenStop,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = LocalCnInsets.current.articleButtonSide,
                            bottom = LocalCnInsets.current.articleControlBottom
                        )
                )
            }
        }
    }
}

@Composable
private fun ArticleLoading(actions: ArticleActions, modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
        ) {
            CnSkeletonBox(modifier = Modifier.fillMaxSize(), shape = CnShape.sm)
            CnIconButton(
                icon = PhosphorIcons.arrowLeft,
                contentDescription = stringResource(R.string.article_back),
                onClick = actions.onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        top = insets.articleButtonTop,
                        start = insets.articleButtonSide
                    ),
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                autoMirror = true
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CnSpacing.md)
            ) {
                CnSpinner(size = 24.dp)
                CnText(
                    text = stringResource(R.string.article_loading),
                    style = CnType.textSm,
                    color = palette.textMuted
                )
            }
        }
    }
}

@Composable
internal fun ArticleMessage(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = message,
            icon = PhosphorIcons.warningCircle,
            actionLabel = actionLabel,
            onAction = onAction
        )
    }
}
