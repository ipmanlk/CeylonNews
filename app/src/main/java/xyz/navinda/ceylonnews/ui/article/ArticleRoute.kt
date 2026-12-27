package xyz.navinda.ceylonnews.ui.article

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.PlatformActions
import xyz.navinda.ceylonnews.ui.common.plainText

/** The article screen on the stored article reader. */
@Composable
fun ArticleRoute(
    id: String,
    url: String? = null,
    feedId: String? = null,
    onOpenArticle: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: StoredArticleViewModel = hiltViewModel()
) {
    LaunchedEffect(id, url, feedId) { viewModel.load(id, url, feedId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    ArticleRouteContent(
        id = id,
        state = state,
        startScroll = viewModel.startScroll,
        speech = viewModel.speech,
        onOpenArticle = onOpenArticle,
        onBack = onBack,
        onRetry = viewModel::retry,
        onToggleSaved = viewModel::toggleSaved,
        onFontSizeChange = viewModel::setArticleFontSize,
        onSaveScroll = viewModel::saveScroll
    )
}

@Composable
private fun ArticleRouteContent(
    id: String,
    state: ArticleUiState,
    startScroll: Flow<Float?>,
    speech: ArticleTts,
    onOpenArticle: (String) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleSaved: () -> Unit,
    onFontSizeChange: (ArticleFontSize) -> Unit,
    onSaveScroll: (String, Float?) -> Unit
) {
    val platform = LocalPlatformActions.current
    val feedback = LocalFeedback.current
    val noBrowser = stringResource(R.string.toast_no_browser)
    val nothingToShare = stringResource(R.string.toast_nothing_to_share)
    val linkCopied = stringResource(R.string.toast_link_copied)
    val installVoiceMessage = stringResource(R.string.listen_install_voice_message)
    val unsupportedVoiceMessage = stringResource(R.string.listen_unsupported_voice_message)
    val installVoiceAction = stringResource(R.string.listen_install_voice_action)
    val voiceSettingsAction = stringResource(R.string.listen_voice_settings_action)
    val voiceSettingsUnavailable = stringResource(R.string.toast_listen_settings_unavailable)
    val listenUnavailable = stringResource(R.string.toast_listen_unavailable)
    val listenFailed = stringResource(R.string.toast_listen_failed)
    val noText = stringResource(R.string.toast_listen_no_text)
    val uriHandler = remember(platform) { PlatformUriHandler(platform) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val listenState by speech.listenState.collectAsStateWithLifecycle()
    val readiness by speech.readiness.collectAsStateWithLifecycle()
    val storyId = state.article?.id ?: id
    val startFraction by produceState<Float?>(initialValue = null, storyId, startScroll) {
        value = null
        startScroll.collect { fraction -> value = fraction }
    }
    LaunchedEffect(storyId) { speech.ensureArticle(storyId) }
    LaunchedEffect(speech) {
        speech.failures.collect { feedback.showToast(listenFailed) }
    }
    DisposableEffect(storyId) { onDispose { speech.stopSession(storyId) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> speech.stop()
                Lifecycle.Event.ON_RESUME -> speech.refreshLanguages()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val listenText = remember(state.blocks, state.text) {
        state.text?.takeIf { it.isNotBlank() } ?: state.blocks.plainText()
    }
    val speechLanguage = state.article?.language ?: state.contentLanguage
    val supportsListenLanguage = speechLanguage?.let { language ->
        language.lowercase() in setOf("si", "ta", "en")
    } == true
    val canListen = readiness == EngineReadiness.Ready &&
        supportsListenLanguage && listenText.isNotBlank()
    val actions = ArticleActions(
        onBack = onBack,
        onRetry = onRetry,
        onToggleSaved = {
            platform.haptics.tick()
            onToggleSaved()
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
        onFontSizeChange = onFontSizeChange,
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
        key(storyId) {
            ArticleScreen(
                state = state,
                actions = actions,
                articleId = storyId,
                startFraction = startFraction,
                onProgress = { onSaveScroll(storyId, it) },
                showListen = canListen,
                listenState = listenState,
                onListenPlay = {
                    when {
                        listenState == ListenState.Playing -> Unit

                        listenState == ListenState.Paused -> speech.resume()

                        listenText.isBlank() -> feedback.showToast(noText)

                        else -> scope.launch {
                            when (speech.speak(listenText, speechLanguage)) {
                                SpeakResult.Spoken -> Unit

                                SpeakResult.NoVoice -> feedback.confirm(
                                    unsupportedVoiceMessage,
                                    voiceSettingsAction
                                ) {
                                    if (!platform.speech.openSettings()) {
                                        feedback.showToast(voiceSettingsUnavailable)
                                    }
                                }

                                SpeakResult.MissingData -> feedback.confirm(
                                    installVoiceMessage,
                                    installVoiceAction
                                ) {
                                    val opened =
                                        platform.speech.installVoice(speech.enginePackage) ||
                                            platform.speech.openSettings()
                                    if (!opened) feedback.showToast(voiceSettingsUnavailable)
                                }

                                SpeakResult.UnsupportedLanguage -> feedback.confirm(
                                    unsupportedVoiceMessage,
                                    voiceSettingsAction
                                ) {
                                    if (!platform.speech.openSettings()) {
                                        feedback.showToast(voiceSettingsUnavailable)
                                    }
                                }

                                SpeakResult.NotReady,
                                SpeakResult.Failed -> feedback.showToast(listenUnavailable)
                            }
                        }
                    }
                },
                onListenPause = { speech.pause() },
                onListenStop = { speech.stop() }
            )
        }
    }
}

private class PlatformUriHandler(private val platform: PlatformActions) : UriHandler {
    override fun openUri(uri: String) {
        platform.links.open(uri)
    }
}
