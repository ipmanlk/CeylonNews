package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.R
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * The rounded search field. It has no Material container: the box draws its own
 * border, swaps to the accent with a soft ring while focused, and shows a clear
 * button once there is text. Enter on the keyboard runs [onSearch]. The label
 * names the field to screen readers even when the placeholder is showing.
 */
@Composable
fun CnSearchBox(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search articles...",
    label: String? = null,
    onSearch: () -> Unit = {},
    onClear: () -> Unit = {},
    focusRequester: FocusRequester? = null
) {
    val palette = LocalCnColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = CnShape.full
    val borderColor = if (focused) palette.accent else palette.border
    val clearLabel = stringResource(R.string.cn_search_clear)

    Box(
        modifier = modifier
            .clip(shape)
            .background(palette.card)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CnIcon(
                icon = PhosphorIcons.magnifyingGlass,
                contentDescription = null,
                size = 20.dp,
                tint = palette.textMuted
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = label ?: placeholder }
                    .then(
                        if (focusRequester != null) {
                            Modifier.focusRequester(focusRequester)
                        } else {
                            Modifier
                        }
                    ),
                enabled = true,
                textStyle = CnType.searchInput.copy(color = palette.textMain),
                singleLine = true,
                cursorBrush = SolidColor(palette.accent),
                interactionSource = interactionSource,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                decorationBox = { innerTextField ->
                    if (value.isEmpty()) {
                        CnText(
                            text = placeholder,
                            style = CnType.searchInput,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    innerTextField()
                }
            )
            if (value.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .cnClickable(onClick = onClear, role = Role.Button),
                    contentAlignment = Alignment.Center
                ) {
                    CnIcon(
                        icon = PhosphorIcons.xCircle,
                        contentDescription = clearLabel,
                        size = 20.dp,
                        tint = palette.textMuted
                    )
                }
            }
        }
    }
}
