package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.health.SourceOutage
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

@Composable
fun SourceSelectionDialog(
    sources: List<SourcePill>,
    choice: SourceChoice,
    recommendedIds: Set<String>,
    outages: Map<String, SourceOutage> = emptyMap(),
    onSave: (SourceChoice) -> Unit,
    onDismiss: () -> Unit
) {
    val initialChecked = remember(sources, choice, recommendedIds) {
        SourceSelectionRules.checkedIds(choice, sources, recommendedIds)
    }
    var checked by remember(sources, choice, recommendedIds) {
        mutableStateOf(initialChecked)
    }
    val resolved = SourceSelectionRules.choiceFor(checked, sources, recommendedIds)
    val palette = LocalCnColors.current
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_choose_sources),
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (resolved == null) {
                    CnText(
                        text = stringResource(R.string.settings_sources_choose_one),
                        style = CnType.textSm,
                        color = palette.danger,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                CnButton(
                    text = stringResource(R.string.settings_sources_done),
                    onClick = {
                        if (resolved != null) {
                            onSave(resolved)
                            onDismiss()
                        }
                    },
                    modifier = Modifier.widthIn(min = 90.dp),
                    variant = CnButtonVariant.Outline,
                    autoWidth = true,
                    enabled = resolved != null
                )
            }
        }
    ) {
        if (recommendedIds.isNotEmpty()) {
            SourceChoiceRadioRow(
                label = stringResource(R.string.settings_sources_recommended),
                description = stringResource(R.string.settings_sources_recommended_description),
                selected = resolved == SourceChoice.Recommended,
                onClick = {
                    checked = SourceSelectionRules.checkedIds(
                        SourceChoice.Recommended,
                        sources,
                        recommendedIds
                    )
                }
            )
        }
        SourceChoiceRadioRow(
            label = stringResource(R.string.settings_sources_all),
            selected = resolved == SourceChoice.All,
            onClick = {
                checked = SourceSelectionRules.checkedIds(
                    SourceChoice.All,
                    sources,
                    recommendedIds
                )
            }
        )
        CnText(
            text = stringResource(R.string.settings_sources_custom_heading),
            style = CnType.textSm,
            color = palette.textSecondary,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
        )
        sources.forEach { source ->
            SourceSelectionRow(
                label = source.name,
                outage = outages[source.id],
                selected = source.id in checked,
                onClick = { checked = SourceSelectionRules.toggle(checked, source.id) }
            )
        }
    }
}

/** A single-choice strategy row with an optional explanation underneath. */
@Composable
private fun SourceChoiceRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    description: String? = null
) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CnSpacing.touchTarget)
            .semantics { this.selected = selected }
            .cnClickable(
                onClick = onClick,
                role = Role.RadioButton,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ChoiceRadioButton(selected)
        Column(modifier = Modifier.weight(1f)) {
            CnText(
                text = label,
                style = CnType.settingLabel,
                color = if (selected) palette.accent else palette.textMain
            )
            if (description != null) {
                CnText(
                    text = description,
                    style = CnType.textSm,
                    color = palette.textSecondary
                )
            }
        }
    }
}

/** One selectable publisher row; the set itself reads as a checkbox. */
@Composable
private fun SourceSelectionRow(
    label: String,
    outage: SourceOutage?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CnSpacing.touchTarget)
            .semantics(mergeDescendants = true) {
                toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
            }
            .cnClickable(
                onClick = onClick,
                role = Role.Checkbox,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SelectionCheckbox(selected, label)
        Column(modifier = Modifier.weight(1f)) {
            CnText(
                text = label,
                style = CnType.settingLabel,
                color = if (selected) palette.accent else palette.textMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (outage != null) {
                CnText(
                    text = sourceOutageText(outage, System.currentTimeMillis()),
                    style = CnType.textSm,
                    color = palette.textSecondary
                )
            }
        }
    }
}

/** A 20dp checkbox outline or fill; decorative, so it adds no semantics. */
@Composable
private fun SelectionCheckbox(selected: Boolean, label: String) {
    val palette = LocalCnColors.current
    Canvas(
        modifier = Modifier
            .size(20.dp)
            .testTag(
                if (selected) "sourceSelectionChecked:$label" else "sourceSelectionEmpty:$label"
            )
    ) {
        val strokeWidth = 2.dp.toPx()
        val half = strokeWidth / 2f
        val corner = CornerRadius(4.dp.toPx())
        if (selected) {
            drawRoundRect(color = palette.accent, cornerRadius = corner)
            val check = Path().apply {
                moveTo(size.width * 0.27f, size.height * 0.52f)
                lineTo(size.width * 0.43f, size.height * 0.68f)
                lineTo(size.width * 0.74f, size.height * 0.34f)
            }
            drawPath(
                path = check,
                color = palette.card,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        } else {
            drawRoundRect(
                color = palette.textSecondary,
                topLeft = Offset(half, half),
                size = Size(size.width - strokeWidth, size.height - strokeWidth),
                cornerRadius = corner,
                style = Stroke(width = strokeWidth)
            )
        }
    }
}

/** A 20dp radio ring with a filled dot when selected; it adds no semantics. */
@Composable
private fun ChoiceRadioButton(selected: Boolean) {
    val palette = LocalCnColors.current
    Canvas(modifier = Modifier.size(20.dp)) {
        val strokeWidth = 2.dp.toPx()
        val radius = (size.minDimension - strokeWidth) / 2f
        drawCircle(
            color = if (selected) palette.accent else palette.textSecondary,
            radius = radius,
            style = Stroke(width = strokeWidth)
        )
        if (selected) {
            drawCircle(color = palette.accent, radius = size.minDimension * 0.24f)
        }
    }
}
