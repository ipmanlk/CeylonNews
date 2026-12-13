package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.R
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * A centred modal with the app's own header and a scale-and-fade entrance. It
 * sizes itself to 90 percent of the width up to 320 dp, keeps at most 90 percent
 * of the window height and scrolls its body, so a long list stays reachable.
 * Tapping the scrim dismisses it.
 */
@Composable
fun CnDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val alpha by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = CnMotion.tween(CnMotion.dialogMs),
            label = "dialogAlpha"
        )
        val scale by animateFloatAsState(
            targetValue = if (shown) 1f else 0.95f,
            animationSpec = CnMotion.tween(CnMotion.dialogMs),
            label = "dialogScale"
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(CnColors.DialogScrim)
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = modifier
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.9f)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale
                        scaleY = scale
                    }
                    .cnShadow(CnShadows.lg, CnShape.lg)
                    .background(LocalCnColors.current.card, CnShape.lg)
                    .pointerInput(Unit) { detectTapGestures { } }
            ) {
                if (title != null) {
                    DialogHeader(title = title, onDismiss = onDismiss)
                }
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    content = content
                )
                footer?.let { action ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        action()
                    }
                }
            }
        }
    }
}

/** The modal header: a title on the left and a close button on the right. */
@Composable
private fun DialogHeader(title: String, onDismiss: () -> Unit) {
    val palette = LocalCnColors.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            CnText(
                text = title,
                style = CnType.modalTitle,
                color = palette.textMain,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Box(
                modifier = Modifier
                    .width(48.dp)
                    .height(48.dp)
                    .cnClickable(
                        onClick = onDismiss,
                        onClickLabel = stringResource(R.string.cn_dialog_close),
                        pressedScale = 0.95f
                    ),
                contentAlignment = Alignment.Center
            ) {
                CnIcon(
                    icon = PhosphorIcons.x,
                    contentDescription = stringResource(R.string.cn_dialog_close),
                    size = 24.dp,
                    tint = palette.textMuted
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
    }
}

/**
 * A confirmation modal: a message and a pair of buttons. The confirm button
 * uses the outline danger style so red text is never drawn on a red fill. A
 * short window stacks the buttons so both labels keep their full width.
 */
@Composable
fun CnConfirmDialog(
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    cancelLabel: String? = null
) {
    val cancel = cancelLabel ?: stringResource(R.string.cn_dialog_cancel)
    val stacked = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    } < StackedActionsHeight
    CnDialog(onDismiss = onDismiss, modifier = modifier, title = title) {
        CnText(
            text = message,
            style = CnType.paragraph,
            color = LocalCnColors.current.textSecondary,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        if (stacked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CnButton(
                    text = cancel,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    variant = CnButtonVariant.Outline,
                    autoWidth = true
                )
                CnButton(
                    text = confirmLabel,
                    onClick = onConfirm,
                    modifier = Modifier.fillMaxWidth(),
                    variant = CnButtonVariant.DangerOutline,
                    autoWidth = true
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
            ) {
                Box(modifier = Modifier.widthIn(min = 90.dp)) {
                    CnButton(
                        text = cancel,
                        onClick = onDismiss,
                        variant = CnButtonVariant.Outline,
                        autoWidth = true
                    )
                }
                Box(modifier = Modifier.widthIn(min = 90.dp)) {
                    CnButton(
                        text = confirmLabel,
                        onClick = onConfirm,
                        variant = CnButtonVariant.DangerOutline,
                        autoWidth = true
                    )
                }
            }
        }
    }
}

/** The window height below which confirmation buttons stack. */
private val StackedActionsHeight = 560.dp
