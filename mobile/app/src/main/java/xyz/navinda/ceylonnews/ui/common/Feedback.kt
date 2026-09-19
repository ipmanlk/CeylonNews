package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import xyz.navinda.ceylonnews.designsystem.components.CnConfirmDialog
import xyz.navinda.ceylonnews.designsystem.components.CnToast
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets

/** A confirmation the user must answer before the action runs. */
data class ConfirmRequest(val message: String, val confirmLabel: String, val onConfirm: () -> Unit)

/**
 * The single place screens ask for a toast or a confirmation, so no screen has
 * to own its own overlay.
 */
@Stable
class FeedbackController {
    var toastMessage by mutableStateOf<String?>(null)
        private set
    var confirmRequest by mutableStateOf<ConfirmRequest?>(null)
        private set

    fun showToast(message: String) {
        toastMessage = message
    }

    fun dismissToast() {
        toastMessage = null
    }

    fun confirm(message: String, confirmLabel: String, onConfirm: () -> Unit) {
        confirmRequest = ConfirmRequest(message, confirmLabel, onConfirm)
    }

    fun dismissConfirm() {
        confirmRequest = null
    }
}

val LocalFeedback = staticCompositionLocalOf<FeedbackController> {
    error("FeedbackController is not provided")
}

/** How long a toast stays on screen before it fades out. */
private const val TOAST_VISIBLE_MILLIS = 2_500L

/** Draws the toast and the confirmation dialog on top of everything else. */
@Composable
fun FeedbackHost(controller: FeedbackController) {
    val toast = controller.toastMessage
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(TOAST_VISIBLE_MILLIS)
            controller.dismissToast()
        }
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter
    ) {
        CnToast(
            message = toast.orEmpty(),
            visible = toast != null,
            modifier = Modifier.padding(bottom = LocalCnInsets.current.feedbackBottom)
        )
    }
    controller.confirmRequest?.let { request ->
        CnConfirmDialog(
            message = request.message,
            confirmLabel = request.confirmLabel,
            onConfirm = {
                controller.dismissConfirm()
                request.onConfirm()
            },
            onDismiss = controller::dismissConfirm
        )
    }
}
