package xyz.navinda.ceylonnews.ui.article

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState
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
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.PlatformActions
import xyz.navinda.ceylonnews.ui.common.plainText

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
fun ArticleRoute(
    id: String,
    url: String? = null,
    onOpenArticle: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: ArticleViewModel = hiltViewModel()
) {
    LaunchedEffect(id, url) { viewModel.load(id, url) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val startFraction by viewModel.startScroll.collectAsStateWithLifecycle(initialValue = null)
    val platform = LocalPlatformActions.current
    val feedback = LocalFeedback.current
    val noBrowser = stringResource(R.string.toast_no_browser)
    val nothingToShare = stringResource(R.string.toast_nothing_to_share)
    val linkCopied = stringResource(R.string.toast_link_copied)
    val noVoice = stringResource(R.string.toast_listen_no_voice)
    val listenUnavailable = stringResource(R.string.toast_listen_unavailable)
    val noText = stringResource(R.string.toast_listen_no_text)
    val uriHandler = remember(platform) { PlatformUriHandler(platform) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val speech = viewModel.speech
    val listenState by speech.listenState.collectAsStateWithLifecycle()
    val spokenCodes by speech.spokenCodes.collectAsStateWithLifecycle()
    LaunchedEffect(id) { speech.ensureArticle(id) }
    DisposableEffect(id) { onDispose { speech.stopSession(id) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) speech.stop()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // The reader only offers the voice when the engine is connected and speaks
    // the article's language.
    val canListen = state.article?.language?.let { language ->
        ttsLocale(language).language in spokenCodes
    } == true
    val actions = ArticleActions(
        onBack = onBack,
        onRetry = viewModel::retry,
        onToggleSaved = {
            platform.haptics.tick()
            viewModel.toggleSaved()
        },
        onShare = {
            state.article?.let { article ->
                if (!platform.share.share(article.title, article.url)) {
                    feedback.showToast(nothingToShare)
                }
            }
        },
        onOpenArticle = onOpenArticle,
        onReadOriginal = { url ->
            if (!platform.links.open(url)) feedback.showToast(noBrowser)
        },
        onFontSizeChange = viewModel::setArticleFontSize,
        onCopyLink = {
            state.article?.let { article ->
                scope.launch {
                    clipboard.setClipEntry(
                        ClipEntry(ClipData.newPlainText(article.title, article.url))
                    )
                    feedback.showToast(linkCopied)
                }
            }
        }
    )
    CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        ArticleScreen(
            state = state,
            actions = actions,
            articleId = state.article?.id ?: id,
            startFraction = startFraction,
            onProgress = { viewModel.saveScroll(state.article?.id ?: id, it) },
            showListen = canListen,
            listenState = listenState,
            onListenPlay = {
                val text = state.blocks.plainText().takeIf { it.isNotBlank() }
                if (text == null) {
                    feedback.showToast(noText)
                } else {
                    scope.launch {
                        when (speech.speak(text, state.article?.language)) {
                            SpeakResult.Spoken -> Unit
                            SpeakResult.NoVoice -> feedback.showToast(noVoice)
                            SpeakResult.NotReady -> feedback.showToast(listenUnavailable)
                        }
                    }
                }
            },
            onListenPause = { speech.pause() },
            onListenStop = { speech.stop() }
        )
    }
}

private class PlatformUriHandler(private val platform: PlatformActions) : UriHandler {
    override fun openUri(uri: String) {
        platform.links.open(uri)
    }
}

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

        state.failed -> ArticleMessage(
            message = stringResource(R.string.article_failed),
            actionLabel = stringResource(R.string.article_retry),
            onAction = actions.onRetry,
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
                            bottom = LocalCnInsets.current.feedbackBottom
                        )
                )
            }
        }
    }
}

@Composable
internal fun ArticleFloatingButtons(
    state: ArticleUiState,
    actions: ArticleActions,
    onTextSizeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val hazeState = LocalCnHazeState.current
    Box(modifier = modifier) {
        CnIconButton(
            icon = PhosphorIcons.arrowLeft,
            contentDescription = stringResource(R.string.article_back),
            onClick = actions.onBack,
            modifier = Modifier.align(Alignment.TopStart),
            tint = palette.textMain,
            background = palette.glassBackground,
            borderColor = palette.glassBorder,
            hazeState = hazeState,
            autoMirror = true
        )
        Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(CnSpacing.md)
        ) {
            CnIconButton(
                icon = PhosphorIcons.copy,
                contentDescription = stringResource(R.string.article_copy_link),
                onClick = actions.onCopyLink,
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.arrowSquareOut,
                contentDescription = stringResource(R.string.article_open_original),
                onClick = {
                    state.article?.let { actions.onReadOriginal(it.url) }
                },
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.textAa,
                contentDescription = stringResource(R.string.article_text_size),
                onClick = onTextSizeClick,
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.shareNetwork,
                contentDescription = stringResource(R.string.article_share),
                onClick = actions.onShare,
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.bookmarkSimple,
                contentDescription = stringResource(
                    if (state.saved) R.string.article_remove_saved else R.string.article_save
                ),
                onClick = actions.onToggleSaved,
                tint = if (state.saved) palette.onAccent else palette.textMain,
                background = if (state.saved) palette.accent else palette.glassBackground,
                borderColor = if (state.saved) palette.accent else palette.glassBorder,
                fill = state.saved,
                hazeState = hazeState
            )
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
private fun ArticleMessage(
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
