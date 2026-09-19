package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.repository.CardMenuState

/**
 * The long-press menu wherever it is open. Saving and the read flag run
 * through the shared menu state and confirm with a toast; sharing leaves
 * through the platform sheet and the menu closes on every choice.
 */
@Composable
fun CardMenuDialog(menu: CardMenuState) {
    val article = menu.article.collectAsStateWithLifecycle().value ?: return
    val saved = menu.saved.collectAsStateWithLifecycle().value
    val feedback = LocalFeedback.current
    val platform = LocalPlatformActions.current
    val scope = rememberCoroutineScope()
    val savedMessage = stringResource(R.string.toast_saved)
    val unsavedMessage = stringResource(R.string.toast_unsaved)
    val readMessage = stringResource(R.string.toast_marked_read)
    val unreadMessage = stringResource(R.string.toast_marked_unread)
    val nothingToShare = stringResource(R.string.toast_nothing_to_share)

    CardMenu(
        article = article,
        saved = saved,
        onDismiss = menu::dismiss,
        onToggleSave = {
            scope.launch {
                val nowSaved = menu.toggleSave()
                feedback.showToast(if (nowSaved) savedMessage else unsavedMessage)
                menu.dismiss()
            }
        },
        onShare = article.url?.let { url ->
            {
                if (!platform.share.share(article.title, url)) {
                    feedback.showToast(nothingToShare)
                }
                menu.dismiss()
            }
        },
        onToggleRead = {
            scope.launch {
                val nowRead = menu.toggleRead()
                feedback.showToast(if (nowRead) readMessage else unreadMessage)
                menu.dismiss()
            }
        }
    )
}
