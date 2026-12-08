package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.repository.CacheUsage
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.Languages
import xyz.navinda.ceylonnews.ui.common.fontSizeName

/** The modal a settings row or button can open. */
internal enum class SettingsDialog {
    Theme,
    Language,
    Density,
    FontSize,
    RefreshInterval,
    ImageLoading,
    VideoLoading,
    AlertInterval,
    CacheDetails,
    ClearCache,
    Reset,
    Contact
}

internal const val WEB_URL = "https://minihq.app"
internal const val MAIL_URL = "mailto:support@minihq.app"

@Composable
internal fun LanguageDialog(
    current: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_content_language)
    ) {
        Languages.choices.forEach { language ->
            DialogChoiceRow(
                label = Languages.endonym(language),
                selected = language.code == current,
                onClick = { onSelect(language.code) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun FontSizeDialog(
    current: ArticleFontSize,
    onSelect: (ArticleFontSize) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_article_text_size)
    ) {
        ArticleFontSize.entries.forEach { size ->
            DialogChoiceRow(
                label = fontSizeName(size),
                selected = size == current,
                onClick = { onSelect(size) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun DensityDialog(
    current: FeedDensity,
    onSelect: (FeedDensity) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_feed_density)
    ) {
        FeedDensity.entries.forEach { density ->
            DialogChoiceRow(
                label = densityName(density),
                selected = density == current,
                onClick = { onSelect(density) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun RefreshIntervalDialog(
    current: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_refresh_interval)
    ) {
        listOf(30, 60, 120, 180).forEach { minutes ->
            DialogChoiceRow(
                label = refreshIntervalName(minutes),
                selected = minutes == current,
                onClick = { onSelect(minutes) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun ImageLoadingDialog(
    current: ImageLoading,
    onSelect: (ImageLoading) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_images)
    ) {
        ImageLoading.entries.forEach { mode ->
            DialogChoiceRow(
                label = imageLoadingName(mode),
                selected = mode == current,
                onClick = { onSelect(mode) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun VideoLoadingDialog(
    current: VideoLoading,
    onSelect: (VideoLoading) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_video_players)
    ) {
        VideoLoading.entries.forEach { mode ->
            DialogChoiceRow(
                label = videoLoadingName(mode),
                selected = mode == current,
                onClick = { onSelect(mode) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun AlertIntervalDialog(
    current: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_alert_interval)
    ) {
        listOf(0, 60, 120, 240).forEach { minutes ->
            DialogChoiceRow(
                label = alertIntervalName(minutes),
                selected = minutes == current,
                onClick = { onSelect(minutes) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun CacheDetailsDialog(
    cache: CacheSizeState,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_cache_details)
    ) {
        val usage = (cache as? CacheSizeState.Value)?.usage
        val values = listOf(
            R.string.settings_storage_articles to usage?.articleBytes,
            R.string.settings_storage_http to usage?.httpBytes,
            R.string.settings_storage_images to usage?.imageBytes,
            R.string.settings_storage_saved_images to usage?.savedImageBytes
        )
        values.forEachIndexed { index, (label, bytes) ->
            CnSettingRow(
                label = stringResource(label),
                value = when {
                    bytes != null -> Formatters.cacheSize(bytes)
                    cache is CacheSizeState.Loading -> stringResource(R.string.settings_calculating)
                    else -> stringResource(R.string.settings_not_available)
                },
                showDivider = index != values.lastIndex
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
internal fun ContactDialog(onWeb: () -> Unit, onMail: () -> Unit, onDismiss: () -> Unit) {
    CnDialog(onDismiss = onDismiss, title = stringResource(R.string.settings_contact)) {
        CnSettingRow(
            label = stringResource(R.string.settings_web),
            value = "minihq.app",
            showCaret = true,
            onClick = {
                onWeb()
                onDismiss()
            }
        )
        CnSettingRow(
            label = stringResource(R.string.settings_mail),
            value = "support@minihq.app",
            showCaret = true,
            showDivider = false,
            onClick = {
                onMail()
                onDismiss()
            }
        )
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
private fun DialogChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
            .padding(vertical = 14.dp)
    ) {
        CnText(
            text = label,
            style = CnType.settingLabel,
            color = if (selected) palette.accent else palette.textMain
        )
    }
}

@Composable
internal fun densityName(density: FeedDensity): String = stringResource(
    when (density) {
        FeedDensity.Comfortable -> R.string.feed_density_comfortable
        FeedDensity.Compact -> R.string.feed_density_compact
    }
)

@Composable
internal fun imageLoadingName(mode: ImageLoading): String = stringResource(
    when (mode) {
        ImageLoading.Always -> R.string.settings_image_always
        ImageLoading.UnmeteredOnly -> R.string.settings_image_unmetered
        ImageLoading.Never -> R.string.settings_image_never
    }
)

@Composable
internal fun videoLoadingName(mode: VideoLoading): String = stringResource(
    when (mode) {
        VideoLoading.WithArticle -> R.string.settings_video_with_article
        VideoLoading.TapToLoad -> R.string.settings_video_tap
    }
)

@Composable
internal fun alertIntervalName(minutes: Int): String = stringResource(
    when (minutes) {
        0 -> R.string.settings_alert_every_refresh
        120 -> R.string.settings_alert_2_hours
        240 -> R.string.settings_alert_4_hours
        else -> R.string.settings_alert_1_hour
    }
)

@Composable
internal fun refreshIntervalName(minutes: Int): String = stringResource(
    when (minutes) {
        30 -> R.string.settings_refresh_30
        120 -> R.string.settings_refresh_120
        180 -> R.string.settings_refresh_180
        else -> R.string.settings_refresh_60
    }
)
