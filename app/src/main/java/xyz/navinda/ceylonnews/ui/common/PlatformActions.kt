package xyz.navinda.ceylonnews.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.net.toUri

/** The two weights of tactile feedback the app uses. */
enum class HapticTick {
    /** Save, unsave and the new-stories pill. */
    Light,

    /** Crossing the pull-to-refresh threshold. */
    Text
}

/**
 * The small pieces of device behaviour a screen needs. Each one is an interface
 * so a test can watch the call without a device, and the real implementation
 * lives at the app root.
 */
interface Haptics {
    fun tick(type: HapticTick = HapticTick.Light)
}

interface ShareLauncher {
    /** Opens the share sheet for one article. Returns false when nothing can receive it. */
    fun share(title: String, url: String): Boolean

    /** Opens the share sheet for user-created plain text. */
    fun shareText(title: String, text: String): Boolean = false
}

interface LinkOpener {
    /** Opens a link or mail address. Returns false when no app can handle it. */
    fun open(url: String): Boolean
}

interface SpeechSetup {
    fun installVoice(enginePackage: String?): Boolean

    fun openSettings(): Boolean
}

/** The device seams, grouped so a screen takes one parameter instead of three. */
data class PlatformActions(
    val haptics: Haptics,
    val share: ShareLauncher,
    val links: LinkOpener,
    val speech: SpeechSetup
)

/** A no-op set for previews and any code that runs without a device. */
val NoPlatformActions = PlatformActions(
    haptics = object : Haptics {
        override fun tick(type: HapticTick) = Unit
    },
    share = object : ShareLauncher {
        override fun share(title: String, url: String): Boolean = false
    },
    links = object : LinkOpener {
        override fun open(url: String): Boolean = false
    },
    speech = object : SpeechSetup {
        override fun installVoice(enginePackage: String?): Boolean = false

        override fun openSettings(): Boolean = false
    }
)

val LocalPlatformActions = staticCompositionLocalOf { NoPlatformActions }

/** Builds the real device seams from the current context. */
@Composable
fun rememberPlatformActions(): PlatformActions {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    return remember(context, hapticFeedback) {
        PlatformActions(
            haptics = object : Haptics {
                override fun tick(type: HapticTick) {
                    val mapped = when (type) {
                        HapticTick.Light -> HapticFeedbackType.LongPress
                        HapticTick.Text -> HapticFeedbackType.TextHandleMove
                    }
                    hapticFeedback.performHapticFeedback(mapped)
                }
            },
            share = object : ShareLauncher {
                override fun share(
                    title: String,
                    url: String
                ): Boolean = context.sendShare(title, url)

                override fun shareText(title: String, text: String): Boolean =
                    context.sendShareText(title, text)
            },
            links = object : LinkOpener {
                override fun open(url: String): Boolean = context.openLink(url)
            },
            speech = object : SpeechSetup {
                override fun installVoice(enginePackage: String?): Boolean {
                    if (enginePackage == null) return false
                    val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                    intent.setPackage(enginePackage)
                    return context.startIntent(intent)
                }

                override fun openSettings(): Boolean =
                    context.startIntent(Intent("com.android.settings.TTS_SETTINGS"))
            }
        )
    }
}

private fun Context.sendShare(title: String, url: String): Boolean {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, "$title\n$url")
    val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching {
        startActivity(chooser)
    }.isSuccess
}

private fun Context.sendShareText(title: String, text: String): Boolean {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, text)
    val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { startActivity(chooser) }.isSuccess
}

private fun Context.openLink(url: String): Boolean {
    val uri = runCatching { url.toUri() }.getOrNull() ?: return false
    val scheme = uri.scheme.orEmpty().lowercase()
    return when (scheme) {
        "mailto" -> startIntent(Intent(Intent.ACTION_SENDTO, uri))
        "tel" -> startIntent(Intent(Intent.ACTION_DIAL, uri))
        else -> openInCustomTab(uri)
    }
}

private fun Context.openInCustomTab(uri: Uri): Boolean {
    val customTab = CustomTabsIntent.Builder().build()
    customTab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val opened = runCatching { customTab.launchUrl(this, uri) }.isSuccess
    if (opened) return true
    return startIntent(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun Context.startIntent(intent: Intent): Boolean = runCatching {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}.isSuccess
