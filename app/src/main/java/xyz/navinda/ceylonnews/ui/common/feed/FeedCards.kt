package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnCardHero
import xyz.navinda.ceylonnews.designsystem.components.CnCardStandard
import xyz.navinda.ceylonnews.designsystem.components.CnPill
import xyz.navinda.ceylonnews.designsystem.components.CnSkeletonBox
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.readMinutes
import xyz.navinda.ceylonnews.ui.common.timeDisplay

/** The horizontal source filter. "All" is active while nothing is selected. */
@Composable
fun SourcePillsRow(
    sources: List<SourcePill>,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState()
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnPill(
            text = stringResource(R.string.home_source_all),
            selected = selectedIds.isEmpty(),
            onClick = onClear,
            modifier = Modifier.padding(
                start = CnSpacing.containerPadding,
                end = 8.dp
            )
        )
        LazyRow(
            modifier = Modifier.weight(1f),
            state = state,
            contentPadding = PaddingValues(end = CnSpacing.containerPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items = sources, key = { it.id }) { source ->
                CnPill(
                    text = source.name,
                    selected = source.id in selectedIds,
                    onClick = { onToggle(source.id) }
                )
            }
        }
    }
}

/**
 * One feed card. The recipe normally follows the item's position, while the
 * featured carousel can force its pages to use the hero treatment. The card
 * keeps the centred column's side margin so it never touches the screen edge.
 */
@Composable
fun FeedCard(
    index: Int,
    item: FeedItem,
    now: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    readLabel: String = "Read",
    actionsLabel: String = "Show actions",
    onLongPress: (() -> Unit)? = null,
    sourceClickLabel: String = "Show source feed",
    onOpenSource: ((String, String) -> Unit)? = null,
    density: FeedDensity = FeedDensity.Comfortable,
    recipeOverride: CardRecipe? = null,
    cardModifier: Modifier = Modifier,
    cardBottomPadding: Dp = 32.dp
) {
    val article = item.article
    val recency = articleTimeLabel(article.timeDisplay(), now)
    val minutes = readMinutes(article.language, article.wordCount, article.excerpt)
    val readTime = minutes?.let {
        pluralStringResource(R.plurals.read_time_minutes, it, it)
    }
    val meta = if (readTime != null) "$recency • $readTime" else recency
    var heroFailed by remember(article.imageUrl) { mutableStateOf(false) }
    val heroImage: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? =
        article.imageUrl
            ?.takeIf { it.isNotBlank() && !heroFailed }
            ?.let { url ->
                {
                    ArticleImage(
                        url,
                        null,
                        Modifier.fillMaxSize(),
                        placeholderCaption = "",
                        referer = article.imageReferer,
                        onLoadState = { loaded -> if (!loaded) heroFailed = true }
                    )
                }
            }
    FeedEntrance(
        index = index,
        modifier = modifier.padding(horizontal = CnSpacing.containerPadding)
    ) {
        when (recipeOverride ?: cardRecipe(density, index)) {
            CardRecipe.Hero -> CnCardHero(
                title = article.title,
                source = article.sourceName,
                meta = meta,
                image = heroImage,
                onClick = onClick,
                modifier = cardModifier.padding(bottom = cardBottomPadding),
                excerpt = if (heroImage == null) {
                    distinctExcerpt(article.title, article.excerpt)
                } else {
                    null
                },
                isRead = item.isRead,
                readLabel = readLabel,
                onLongClick = onLongPress,
                onLongClickLabel = actionsLabel,
                onSourceClick = onOpenSource?.let { open ->
                    { open(article.sourceId, article.sourceName) }
                },
                sourceClickLabel = sourceClickLabel
            )

            CardRecipe.Standard -> CnCardStandard(
                title = article.title,
                source = article.sourceName,
                meta = recency,
                metaSecondary = readTime,
                image = {
                    ArticleImage(
                        article.imageUrl,
                        null,
                        Modifier.fillMaxSize(),
                        referer = article.imageReferer
                    )
                },
                onClick = onClick,
                modifier = cardModifier.padding(bottom = CnSpacing.lg),
                isRead = item.isRead,
                readLabel = readLabel,
                onLongClick = onLongPress,
                onLongClickLabel = actionsLabel,
                onSourceClick = onOpenSource?.let { open ->
                    { open(article.sourceId, article.sourceName) }
                },
                sourceClickLabel = sourceClickLabel
            )

            CardRecipe.Compact -> CnCardCompact(
                title = article.title,
                meta = "${article.sourceName} • $meta",
                image = {
                    ArticleImage(
                        article.imageUrl,
                        null,
                        Modifier.fillMaxSize(),
                        referer = article.imageReferer
                    )
                },
                onClick = onClick,
                modifier = cardModifier.padding(bottom = CnSpacing.lg),
                isRead = item.isRead,
                readLabel = readLabel,
                onLongClick = onLongPress,
                onLongClickLabel = actionsLabel
            )
        }
    }
}

/**
 * Fades and lifts a card into place on its first appearance, waiting out the
 * delay its position in the feed earns first. The card counts as entered once
 * the animation finishes, so scrolling back to it settles immediately instead
 * of replaying the entrance. The session gate settles later cards immediately,
 * so the entrance runs once per session rather than on every paging load.
 */
@Composable
private fun FeedEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var entered by rememberSaveable { mutableStateOf(FeedEntranceSession.finished) }
    val progress = remember { Animatable(if (entered) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (entered) return@LaunchedEffect
        // Cards composed after the first frame of the entrance settle
        // immediately; only the cards already on screen run the stagger.
        FeedEntranceSession.finish()
        delay(staggerDelay(index).toLong())
        progress.animateTo(
            targetValue = 1f,
            animationSpec = CnMotion.enterTween(CnMotion.feedEnterMs)
        )
        entered = true
    }
    // The layer exists only while the entrance animates; a settled card draws
    // straight into its parent instead of compositing through a render node.
    val entrance = if (entered) {
        Modifier
    } else {
        Modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * CnMotion.feedEnterRiseDp * density
        }
    }
    Box(modifier = modifier.fillMaxWidth().then(entrance)) {
        content()
    }
}

/** The delay a card waits before its entrance, by position in the feed. */
private fun staggerDelay(index: Int): Int = when (index) {
    0 -> CnMotion.staggerHeroMs
    in 1..3 -> CnMotion.staggerStandardMs[index - 1]
    else -> 0
}

/**
 * The session gate for the feed entrance. The first card to start settles
 * every card composed later, so paging loads, tab switches and cards scrolled
 * into view during the entrance never replay it.
 */
internal object FeedEntranceSession {
    var finished: Boolean = false
        private set

    fun finish() {
        finished = true
    }
}

/** The first-load placeholder, shown only when the cache has nothing yet. */
@Composable
fun HomeSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding)
    ) {
        CnSkeletonBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp),
            shape = CnShape.xl
        )
        Spacer(modifier = Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CnSkeletonBox(modifier = Modifier.size(32.dp), shape = CnShape.full)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                CnSkeletonBox(
                    modifier = Modifier.width(120.dp).height(12.dp),
                    shape = CnShape.skeletonBar
                )
                Spacer(modifier = Modifier.height(6.dp))
                CnSkeletonBox(
                    modifier = Modifier.width(80.dp).height(12.dp),
                    shape = CnShape.skeletonBar
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        CnSkeletonBox(
            modifier = Modifier.fillMaxWidth(0.8f).height(20.dp),
            shape = CnShape.skeletonBar
        )
        Spacer(modifier = Modifier.height(8.dp))
        CnSkeletonBox(
            modifier = Modifier.fillMaxWidth().height(15.dp),
            shape = CnShape.skeletonBar
        )
        Spacer(modifier = Modifier.height(8.dp))
        CnSkeletonBox(
            modifier = Modifier.fillMaxWidth(0.7f).height(15.dp),
            shape = CnShape.skeletonBar
        )
        Spacer(modifier = Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .clip(CnShape.skeletonBar)
        ) {
            CnSkeletonBox(modifier = Modifier.fillMaxSize())
        }
        Spacer(modifier = Modifier.height(16.dp))
        repeat(2) {
            HomeStandardSkeleton()
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun HomeStandardSkeleton() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CnSkeletonBox(
            modifier = Modifier.size(110.dp),
            shape = CnShape.md
        )
        Column(modifier = Modifier.weight(1f)) {
            CnSkeletonBox(
                modifier = Modifier.fillMaxWidth().height(16.dp),
                shape = CnShape.skeletonBar
            )
            Spacer(modifier = Modifier.height(8.dp))
            CnSkeletonBox(
                modifier = Modifier.fillMaxWidth(0.9f).height(16.dp),
                shape = CnShape.skeletonBar
            )
            Spacer(modifier = Modifier.height(8.dp))
            CnSkeletonBox(
                modifier = Modifier.fillMaxWidth(0.5f).height(16.dp),
                shape = CnShape.skeletonBar
            )
        }
    }
}

/** Keeps the pager's row height while a card's page is still loading. */
@Composable
internal fun FeedPlaceholderCard(featured: Boolean) {
    if (featured) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CnSpacing.containerPadding)
        ) {
            CnSkeletonBox(
                modifier = Modifier.fillMaxWidth().height(280.dp),
                shape = CnShape.xl
            )
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = CnSpacing.containerPadding,
                    vertical = CnSpacing.md
                )
        ) {
            HomeStandardSkeleton()
        }
    }
}
