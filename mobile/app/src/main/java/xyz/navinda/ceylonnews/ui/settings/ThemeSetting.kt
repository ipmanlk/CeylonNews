package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The human name of a theme choice. */
@Composable
fun themeName(theme: ThemeChoice): String = stringResource(
    when (theme) {
        ThemeChoice.System -> R.string.theme_system
        ThemeChoice.Light -> R.string.theme_light
        ThemeChoice.Dark -> R.string.theme_dark
        ThemeChoice.Black -> R.string.theme_black
    }
)

/** The theme choices in the app's dialog, with the active one marked selected. */
@Composable
fun ThemeDialog(
    current: ThemeChoice,
    onSelect: (ThemeChoice) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_theme)
    ) {
        ThemeChoice.entries.forEach { theme ->
            ThemeChoiceRow(
                theme = theme,
                selected = theme == current,
                onClick = { onSelect(theme) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
private fun ThemeChoiceRow(theme: ThemeChoice, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    CnText(
        text = themeName(theme),
        style = CnType.settingLabel,
        color = if (selected) palette.accent else palette.textMain,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
            .padding(vertical = 14.dp)
    )
}
