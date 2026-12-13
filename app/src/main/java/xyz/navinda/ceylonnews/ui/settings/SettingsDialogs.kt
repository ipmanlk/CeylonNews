package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.repository.CacheUsage
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnChoiceRow
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.Languages
import xyz.navinda.ceylonnews.ui.common.SourcePill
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
    ChooseSources,
    CacheDetails,
    ClearCache,
    Reset
}

internal const val WEB_URL = "https://minihq.app"
internal const val PRIVACY_URL =
    "https://navinda.me/apps/privacy/cn/privacy_policy.html"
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
internal fun SourceSelectionDialog(
    sources: List<SourcePill>,
    selected: Set<String>?,
    onSave: (Set<String>?) -> Unit,
    onDismiss: () -> Unit
) {
    var selection by remember(sources, selected) { mutableStateOf(selected) }
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_choose_sources),
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                CnButton(
                    text = stringResource(R.string.settings_sources_done),
                    onClick = {
                        onSave(selection)
                        onDismiss()
                    },
                    modifier = Modifier.widthIn(min = 90.dp),
                    variant = CnButtonVariant.Outline,
                    autoWidth = true
                )
            }
        }
    ) {
        CnText(
            text = stringResource(R.string.settings_choose_sources_description),
            style = CnType.textSm,
            color = LocalCnColors.current.textSecondary,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )
        SourceSelectionRow(
            label = stringResource(R.string.settings_sources_all),
            selected = selection == null,
            onClick = { selection = null }
        )
        sources.forEach { source ->
            SourceSelectionRow(
                label = source.name,
                selected = selection?.contains(source.id) == true,
                onClick = {
                    selection = HomeFilters.toggle(selection, sources, source.id)
                }
            )
        }
    }
}

/** One selectable publisher row; the set itself reads as a checkbox. */
@Composable
private fun SourceSelectionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CnSpacing.touchTarget)
            .semantics { this.selected = selected }
            .cnClickable(
                onClick = onClick,
                role = Role.Checkbox,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnText(
            text = label,
            style = CnType.settingLabel,
            color = if (selected) palette.accent else palette.textMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            CnIcon(
                icon = PhosphorIcons.checkCircle,
                contentDescription = null,
                size = 20.dp,
                tint = palette.accent
            )
        }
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
        val values = listOf(
            R.string.settings_storage_articles to CacheUsage::articleBytes,
            R.string.settings_storage_http to CacheUsage::httpBytes,
            R.string.settings_storage_images to CacheUsage::imageBytes,
            R.string.settings_storage_saved_images to CacheUsage::savedImageBytes
        )
        values.forEachIndexed { index, (label, bytes) ->
            CnSettingRow(
                label = stringResource(label),
                value = cacheBucket(cache, bytes),
                showDivider = index != values.lastIndex
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
private fun DialogChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    CnChoiceRow(label = label, selected = selected, onClick = onClick)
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
