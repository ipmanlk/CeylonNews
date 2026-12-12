package xyz.navinda.ceylonnews.ui.language

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.Languages

@Composable
fun LanguageRoute(viewModel: LanguageViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LanguageScreen(state = state, onSelect = viewModel::select)
}

@Composable
fun LanguageScreen(
    state: LanguageUiState,
    onSelect: (Language) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = CnSpacing.containerPadding),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .padding(vertical = 32.dp)
        ) {
            LanguageHero()
            Spacer(modifier = Modifier.height(CnSpacing.xl))
            CnText(
                text = stringResource(R.string.language_choose_hint),
                style = CnType.textSm,
                color = palette.textSecondary
            )
            Spacer(modifier = Modifier.height(CnSpacing.md))
            Languages.choices.forEachIndexed { index, language ->
                LanguageRow(
                    language = language,
                    selected = language == state.highlighted,
                    onClick = { onSelect(language) }
                )
                if (index != Languages.choices.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(palette.border)
                    )
                }
            }
            Spacer(modifier = Modifier.height(CnSpacing.xl))
            CnText(
                text = stringResource(R.string.language_footer),
                style = CnType.footerNote,
                color = palette.textMuted
            )
        }
    }
}

@Composable
private fun LanguageHero() {
    val palette = LocalCnColors.current
    CnText(
        text = stringResource(R.string.app_name),
        style = CnType.h1,
        color = palette.textMain,
        heading = true
    )
    Spacer(modifier = Modifier.height(CnSpacing.sm))
    Box(
        modifier = Modifier
            .width(48.dp)
            .height(3.dp)
            .background(palette.accent)
    )
    Spacer(modifier = Modifier.height(CnSpacing.sm))
    CnText(
        text = stringResource(R.string.language_subtitle),
        style = CnType.paragraph,
        color = palette.textMuted
    )
}

@Composable
private fun LanguageRow(language: Language, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    val label = when (language) {
        Language.Si -> stringResource(R.string.search_language_si)
        Language.Ta -> stringResource(R.string.search_language_ta)
        else -> stringResource(R.string.search_language_en)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 0.995f)
            .padding(vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            CnText(
                text = Languages.endonym(language),
                style = CnType.langButton,
                color = palette.textMain
            )
            if (language != Language.En) {
                Spacer(modifier = Modifier.height(2.dp))
                CnText(
                    text = label,
                    style = CnType.textSm,
                    color = palette.textMuted
                )
            }
        }
        if (selected) {
            CnIcon(
                icon = PhosphorIcons.check,
                contentDescription = null,
                size = 22.dp,
                tint = palette.accent
            )
        }
    }
}
