package xyz.navinda.ceylonnews.ui.language

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.Languages

@Composable
fun LanguageRoute(viewModel: LanguageViewModel = hiltViewModel()) {
    LanguageScreen(onSelect = viewModel::select)
}

@Composable
fun LanguageScreen(
    onSelect: (Language) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = statusBarInset, bottom = navigationBarInset)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CnSpacing.xl)
                .padding(top = 72.dp, bottom = CnSpacing.xl),
            verticalArrangement = Arrangement.Top
        ) {
            LanguageHero()
            Spacer(modifier = Modifier.height(CnSpacing.xl + CnSpacing.xs))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(palette.border)
            )
            Spacer(modifier = Modifier.height(CnSpacing.xl))
            CnText(
                text = stringResource(R.string.language_choose_heading),
                style = CnType.homeSection,
                color = palette.textMain,
                heading = true
            )
            Spacer(modifier = Modifier.height(CnSpacing.xs))
            CnText(
                text = stringResource(R.string.language_choose_hint),
                style = CnType.paragraph,
                color = palette.textSecondary
            )
            Spacer(modifier = Modifier.height(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Languages.choices.forEach { language ->
                    LanguageCard(language = language, onClick = { onSelect(language) })
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CnSpacing.xl)
                .padding(bottom = CnSpacing.md),
            verticalArrangement = Arrangement.spacedBy(CnSpacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CnText(
                text = stringResource(R.string.language_footer),
                style = CnType.footerNote,
                color = palette.textMuted
            )
            CnText(
                text = stringResource(R.string.language_legal_footer),
                style = CnType.footerNote,
                color = palette.textMuted
            )
        }
    }
}

@Composable
private fun LanguageHero() {
    val palette = LocalCnColors.current
    Box(
        modifier = Modifier
            .size(width = 40.dp, height = 4.dp)
            .clip(CnShape.full)
            .background(palette.accent)
    )
    Spacer(modifier = Modifier.height(CnSpacing.md))
    CnText(
        text = stringResource(R.string.app_name),
        style = CnType.h1.copy(fontSize = 40.sp, lineHeight = 44.sp),
        color = palette.textMain,
        heading = true
    )
    Spacer(modifier = Modifier.height(CnSpacing.sm))
    CnText(
        text = stringResource(R.string.language_subtitle),
        style = CnType.body,
        color = palette.textSecondary
    )
}

@Composable
private fun LanguageCard(language: Language, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    val cardTitleStyle = CnType.h2.copy(fontSize = 24.sp, lineHeight = 30.sp)
    val badgeStyle = CnType.h2.copy(fontSize = 26.sp, lineHeight = 34.sp)
    val title = Languages.endonym(language)
    val subtitle = when (language) {
        Language.En -> stringResource(R.string.language_news_english)
        Language.Si -> stringResource(R.string.language_news_sinhala)
        Language.Ta -> stringResource(R.string.language_news_tamil)
        Language.Unknown -> return
    }
    val initial = when (language) {
        Language.En -> "A"
        Language.Si -> "අ"
        Language.Ta -> "த"
        Language.Unknown -> return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CnShape.lg)
            .background(palette.card)
            .border(BorderStroke(1.dp, palette.border), CnShape.lg)
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 0.99f)
            .heightIn(min = 80.dp)
            .padding(horizontal = CnSpacing.lg, vertical = CnSpacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CnShape.langBadge)
                .background(palette.cardHover),
            contentAlignment = Alignment.Center
        ) {
            CnText(
                text = initial,
                style = badgeStyle,
                color = palette.accent
            )
        }
        Spacer(modifier = Modifier.size(CnSpacing.lg))
        Column(modifier = Modifier.weight(1f)) {
            CnText(
                text = title,
                style = cardTitleStyle,
                color = palette.textMain
            )
            CnText(
                text = subtitle,
                style = CnType.paragraph,
                color = palette.textSecondary
            )
        }
        Spacer(modifier = Modifier.size(CnSpacing.md))
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(palette.accentLight),
            contentAlignment = Alignment.Center
        ) {
            CnText(
                text = "→",
                style = CnType.h2,
                color = palette.accent
            )
        }
    }
}
