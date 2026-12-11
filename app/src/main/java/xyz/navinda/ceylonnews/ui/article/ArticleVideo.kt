package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import java.net.URI
import java.util.Locale
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ingest.clean.Video
import xyz.navinda.ceylonnews.ui.common.LocalDataPolicy

/**
 * One embed. A YouTube player runs inside the article through the platform's
 * embedded player, a direct media file plays through Media3, and a provider
 * without a native player, such as Facebook or Vimeo, plays through its own
 * IFrame page in the provider player.
 */
@Composable
internal fun ArticleVideoBlock(block: ContentBlock.Embed) {
    val policy = LocalDataPolicy.current
    var requested by remember(block.url) { mutableStateOf(false) }
    if (policy.videoNeedsTap && !requested) {
        VideoTapToLoad(block = block, onPlay = { requested = true })
    } else {
        ArticleVideoPlayer(block)
    }
}

@Composable
private fun VideoTapToLoad(block: ContentBlock.Embed, onPlay: () -> Unit) {
    val label = videoLabel(block)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
            .aspectRatio(16f / 9f)
            .clip(CnShape.md)
            .background(CnColors.ViewerBackground)
            .testTag("video-tap-to-load")
            .cnClickable(onClick = onPlay, role = Role.Button),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            CnText(
                text = stringResource(R.string.video_tap_to_load),
                style = CnType.textSm,
                color = CnColors.OnAccent,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            CnText(
                text = label,
                style = CnType.textSm,
                color = CnColors.OnAccent.copy(alpha = 0.7f),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ArticleVideoPlayer(block: ContentBlock.Embed) {
    val label = videoLabel(block)
    val videoId = youtubeVideoId(block.url)
    when {
        videoId != null -> InlineYouTubePlayer(videoId = videoId, label = label)

        playableInline(block.url) -> InlinePlayer(url = block.url, label = label)

        else -> safeProviderEmbedUrl(block.url)?.let { embed ->
            ProviderEmbedPlayer(url = embed, label = label)
        }
    }
}

@Composable
private fun videoLabel(block: ContentBlock.Embed): String =
    block.title.takeUnless { it.isNullOrBlank() || it.startsWith("http") }
        ?: block.provider?.replaceFirstChar { it.uppercase() }
        ?: stringResource(R.string.play_video)

/** The embed URL a provider page plays from, or the URL itself when unknown. */
fun providerEmbedUrl(url: String): String {
    val vimeoId = vimeoVideoId(url)
    return if (vimeoId != null) "https://player.vimeo.com/video/$vimeoId" else url
}

/**
 * The provider embed URL when it is an HTTPS Facebook or Vimeo player. The
 * player renders in the platform browser view, so an unknown or insecure URL
 * is not allowed to load.
 */
fun safeProviderEmbedUrl(url: String): String? {
    val candidate = providerEmbedUrl(url)
    val uri = runCatching { URI(candidate.trim()) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val allowed = host == "player.vimeo.com" ||
        host == "facebook.com" ||
        host.endsWith(".facebook.com")
    return candidate.takeIf { allowed }
}

/** The video id when url is a Vimeo page or player link. */
fun vimeoVideoId(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val path = uri.path.orEmpty()
    val candidate = when {
        host == "player.vimeo.com" && path.startsWith("/video/") -> path.removePrefix("/video/")
        host == "vimeo.com" || host.endsWith(".vimeo.com") -> path.trim('/').substringAfterLast('/')
        else -> return null
    }
    val id = candidate.substringBefore('/').substringBefore('?')
    return id.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
}

/** A direct media file plays inline when its extension says it is one. */
fun playableInline(url: String): Boolean {
    if (url.isBlank()) return false
    val last = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
    val extension = last.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return extension in INLINE_VIDEO_EXTENSIONS
}

/** The video id when url is a YouTube watch, embed, shorts or youtu.be link. */
fun youtubeVideoId(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (host == "youtu.be") return extractVideoId(uri.path?.trim('/'))
    val youtube = host == "youtube.com" || host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
    if (!youtube) return null
    val path = uri.path.orEmpty()
    return when {
        path.startsWith("/embed/") -> extractVideoId(path.removePrefix("/embed/"))
        path.startsWith("/live/") -> extractVideoId(path.removePrefix("/live/"))
        path.startsWith("/v/") -> extractVideoId(path.removePrefix("/v/"))
        path.startsWith("/shorts/") -> extractVideoId(path.removePrefix("/shorts/"))
        path.trimEnd('/') == "/watch" -> extractVideoId(queryValue(uri.query, "v"))
        else -> null
    }
}

private fun extractVideoId(value: String?): String? {
    val trimmed = value?.trim('/')
        ?.substringBefore('/')
        ?.substringBefore('&')
        ?.substringBefore('?')
    return trimmed?.takeIf(Video::isYouTubeId)
}

private fun queryValue(query: String?, key: String): String? =
    query?.split('&')?.firstNotNullOfOrNull { pair ->
        if (pair.substringBefore('=') == key) pair.substringAfter('=', "") else null
    }

private val INLINE_VIDEO_EXTENSIONS = setOf("mp4", "webm", "m3u8", "mpd", "mov", "m4v")

@Composable
private fun InlinePlayer(url: String, label: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(url) {
        ExoPlayer.Builder(context)
            // Audio focus makes a second player, or the reader's speech, take
            // over and pause this one instead of both playing at once.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(url))
                playWhenReady = false
                prepare()
            }
    }
    // Leaving the foreground pauses; leaving the screen releases. Audio focus
    // stops a second embed, or the reader's speech, from playing underneath.
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    // The key rebuilds the view when the block at this position changes, so a
    // replaced block never keeps the previous file's player.
    key(url) {
        AndroidView(
            factory = { factoryContext ->
                PlayerView(factoryContext).apply {
                    this.player = player
                    useController = true
                    contentDescription = label
                }
            },
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp)
                .aspectRatio(16f / 9f)
                .clip(CnShape.md)
                .background(CnColors.ViewerBackground)
                .testTag("inline-player"),
            onRelease = { view ->
                view.player = null
            }
        )
    }
}

/**
 * The YouTube embed: YouTube's own IFrame player running inside the article
 * through a lifecycle-aware view, so it pauses with the screen and releases
 * when the article goes away. The video is cued, never autoplayed, matching
 * the player on the publisher's page.
 */
@Composable
private fun InlineYouTubePlayer(videoId: String, label: String, modifier: Modifier = Modifier) {
    if (!Video.isYouTubeId(videoId)) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The key rebuilds the player when the block at this position changes, so
    // a replaced block never keeps the previous video.
    key(videoId) {
        AndroidView(
            factory = { context ->
                YouTubePlayerView(context).apply {
                    contentDescription = label
                    lifecycle.addObserver(this)
                    addYouTubePlayerListener(object : AbstractYouTubePlayerListener() {
                        override fun onReady(youTubePlayer: YouTubePlayer) {
                            youTubePlayer.cueVideo(videoId, 0f)
                        }
                    })
                }
            },
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp)
                .aspectRatio(16f / 9f)
                .clip(CnShape.md)
                .background(CnColors.ViewerBackground)
                .testTag("inline-youtube"),
            update = { view -> view.contentDescription = label },
            onRelease = { view ->
                lifecycle.removeObserver(view)
                view.release()
            }
        )
    }
}
