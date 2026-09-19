package xyz.navinda.ceylonnews.ui.language

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow
import xyz.navinda.ceylonnews.ui.settings.ThemeDialog
import xyz.navinda.ceylonnews.ui.settings.themeName

/** The three endonyms and the trilingual heading, kept as text because they are not translated. */
object Languages {
    const val TRILINGUAL =
        "SELECT YOUR LANGUAGE / කරුණාකර ඔබගේ භාෂාව තෝරන්න / உங்கள் மொழியைத் தேர்ந்தெடுக்கவும்"

    fun endonym(language: Language): String = when (language) {
        Language.Si -> "සිංහල"
        Language.Ta -> "தமிழ்"
        else -> "English"
    }

    fun badge(language: Language): String = when (language) {
        Language.Si -> "SI"
        Language.Ta -> "TA"
        else -> "EN"
    }

    /** The three choices the screen offers, always in this order. */
    val choices = listOf(Language.En, Language.Si, Language.Ta)
}

@Composable
fun LanguageRoute(viewModel: LanguageViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var themeOpen by remember { mutableStateOf(false) }
    LanguageScreen(
        state = state,
        onSelect = viewModel::select,
        onThemeClick = { themeOpen = true }
    )
    if (themeOpen) {
        ThemeDialog(
            current = state.theme,
            onSelect = {
                viewModel.setTheme(it)
                themeOpen = false
            },
            onDismiss = { themeOpen = false }
        )
    }
}

@Composable
fun LanguageScreen(
    state: LanguageUiState,
    onSelect: (Language) -> Unit,
    onThemeClick: () -> Unit,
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
                .padding(vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LanguageHero()
            Spacer(modifier = Modifier.height(CnSpacing.xl))
            CnText(
                text = Languages.TRILINGUAL,
                style = CnType.headerSubtitle,
                color = palette.textMuted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(modifier = Modifier.height(CnSpacing.sm))
            Languages.choices.forEach { language ->
                LanguageCard(
                    language = language,
                    selected = language == state.highlighted,
                    onClick = { onSelect(language) }
                )
                Spacer(modifier = Modifier.height(CnSpacing.md))
            }
            Spacer(modifier = Modifier.height(CnSpacing.md))
            ThemeRow(theme = state.theme, onClick = onThemeClick)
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
    Box(
        modifier = Modifier
            .size(80.dp)
            .clip(CnShape.langIconBox)
            .background(palette.accentLight),
        contentAlignment = Alignment.Center
    ) {
        CnIcon(
            icon = PhosphorIcons.newspaperClipping,
            contentDescription = null,
            fill = true,
            size = 40.dp,
            tint = palette.accent
        )
    }
    Spacer(modifier = Modifier.height(CnSpacing.xl))
    CnText(
        text = stringResource(R.string.app_name),
        style = CnType.h1,
        color = palette.textMain,
        heading = true
    )
    Spacer(modifier = Modifier.height(CnSpacing.sm))
    CnText(
        text = stringResource(R.string.language_subtitle),
        style = CnType.paragraph,
        color = palette.textMuted,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center
    )
}

@Composable
private fun LanguageCard(language: Language, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    val borderColor = if (selected) palette.accent else palette.border
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cnShadow(CnShadows.sm, CnShape.lg)
            .background(palette.card, CnShape.lg)
            .border(1.dp, borderColor, CnShape.lg)
            .clip(CnShape.lg)
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 0.99f)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CnShape.langBadge)
                .background(palette.accentLight),
            contentAlignment = Alignment.Center
        ) {
            CnText(
                text = Languages.badge(language),
                style = CnType.langBadge,
                color = palette.accent
            )
        }
        Spacer(modifier = Modifier.width(CnSpacing.md))
        CnText(
            text = Languages.endonym(language),
            style = CnType.langButton,
            color = palette.textMain,
            modifier = Modifier.weight(1f)
        )
        CnIcon(
            icon = PhosphorIcons.caretRight,
            contentDescription = null,
            size = 20.dp,
            tint = palette.textMuted,
            autoMirror = true
        )
    }
}

@Composable
private fun ThemeRow(theme: ThemeChoice, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CnShape.sm)
                    .background(palette.accentLight),
                contentAlignment = Alignment.Center
            ) {
                CnIcon(
                    icon = PhosphorIcons.moon,
                    contentDescription = null,
                    fill = true,
                    size = 20.dp,
                    tint = palette.accent
                )
            }
            Spacer(modifier = Modifier.width(CnSpacing.md))
            CnText(
                text = stringResource(R.string.language_theme),
                style = CnType.settingLabel,
                color = palette.textMain,
                modifier = Modifier.weight(1f)
            )
            CnText(
                text = themeName(theme),
                style = CnType.settingLabel,
                color = palette.textMuted
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
    }
}
