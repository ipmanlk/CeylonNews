package xyz.navinda.ceylonnews.ui.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** Where a query suggestion comes from. */
enum class SuggestionKind {
    Recent,
    Source,
    Saved,
    History
}

/** One tappable query completion. */
data class QuerySuggestion(val text: String, val kind: SuggestionKind)

/**
 * Local completions for a half-typed query, ranked prefix before substring and
 * recent before sources before saved before history, deduplicated without
 * regard to case and capped. Sources arrive already filtered to the active
 * language by the caller.
 */
fun suggestQueries(
    input: String,
    recent: List<String>,
    sources: List<String>,
    saved: List<String>,
    history: List<String>,
    limit: Int = 5
): List<QuerySuggestion> {
    val needle = input.trim()
    if (needle.isEmpty()) return emptyList()
    val ranked = listOf(
        SuggestionKind.Recent to recent,
        SuggestionKind.Source to sources,
        SuggestionKind.Saved to saved,
        SuggestionKind.History to history
    ).flatMapIndexed { kindOrder, (kind, texts) ->
        texts.mapIndexedNotNull { index, text ->
            val trimmed = text.trim()
            if (trimmed.isEmpty()) {
                null
            } else {
                val position = matchPosition(trimmed, needle) ?: return@mapIndexedNotNull null
                Scored(kindOrder, position, index, trimmed, kind)
            }
        }
    }.sortedWith(compareBy({ it.position }, { it.kindOrder }, { it.index }))
    val seen = mutableSetOf<String>()
    return ranked.mapNotNull { scored ->
        val key = scored.text.lowercase(Locale.ROOT)
        if (seen.add(key)) QuerySuggestion(scored.text, scored.kind) else null
    }.take(limit)
}

private data class Scored(
    val kindOrder: Int,
    val position: Int,
    val index: Int,
    val text: String,
    val kind: SuggestionKind
)

private fun matchPosition(text: String, needle: String): Int? {
    val position = text.lowercase(Locale.ROOT).indexOf(needle.lowercase(Locale.ROOT))
    return position.takeIf { it >= 0 }
}

/** The local completions under a half-typed query. */
@Composable
fun Suggestions(
    suggestions: List<QuerySuggestion>,
    onUseSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        suggestions.forEach { suggestion ->
            SuggestionRow(
                suggestion = suggestion,
                onClick = { onUseSuggestion(suggestion.text) }
            )
        }
    }
}

@Composable
private fun SuggestionRow(suggestion: QuerySuggestion, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
            .padding(horizontal = CnSpacing.containerPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnIcon(
            icon = suggestion.kind.icon(),
            contentDescription = null,
            size = 20.dp,
            tint = palette.textMuted
        )
        Spacer(modifier = Modifier.width(12.dp))
        CnText(
            text = suggestion.text,
            style = CnType.settingLabel,
            color = palette.textMain,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
    }
}

@Composable
private fun SuggestionKind.icon(): PhosphorIcon = when (this) {
    SuggestionKind.Recent -> PhosphorIcons.magnifyingGlass
    SuggestionKind.Source -> PhosphorIcons.newspaper
    SuggestionKind.Saved -> PhosphorIcons.bookmarkSimple
    SuggestionKind.History -> PhosphorIcons.clockCounterClockwise
}
