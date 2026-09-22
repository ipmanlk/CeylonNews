package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The keyed scroll restore across an entry's dispose and return, the way the
 * navigation state holder saves and restores a screen: the anchored row
 * survives the list reloading empty and is reapplied when its content returns.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class KeyedScrollRestoreTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var mounted by mutableStateOf(true)
    private var loaded by mutableStateOf(false)
    private var settled by mutableStateOf(false)

    private val lifetimes = AtomicInteger(0)

    @Volatile
    private var currentState: LazyListState? = null

    @Test
    fun `the anchored row is restored once its content reloads`() {
        loaded = true
        settled = true
        composeRule.setContent { RestorationHost() }
        composeRule.waitForIdle()
        assertEquals(30, currentState!!.firstVisibleItemIndex)
        assertEquals(24, currentState!!.firstVisibleItemScrollOffset)

        // The entry leaves composition, then returns while its content is
        // still reloading, as a paging collection does.
        mounted = false
        composeRule.waitForIdle()
        loaded = false
        settled = false
        mounted = true
        composeRule.waitForIdle()
        assertEquals(0, currentState!!.firstVisibleItemIndex)

        loaded = true
        settled = true
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            val state = currentState!!
            state.firstVisibleItemIndex == 30 && state.firstVisibleItemScrollOffset == 24
        }
        composeRule.waitForIdle()
        assertEquals("row-30", currentState!!.layoutInfo.visibleItemsInfo.first().key)
    }

    @Composable
    private fun RestorationHost() {
        val holder = rememberSaveableStateHolder()
        if (mounted) {
            holder.SaveableStateProvider(ENTRY) { RestoreList() }
        }
    }

    @Composable
    private fun RestoreList() {
        // The first lifetime opens scrolled into the list; the restored one
        // starts at the top, the way a reloaded paging collection does.
        val first = remember { lifetimes.getAndIncrement() == 0 }
        val listState = remember(first) {
            if (first) LazyListState(30, 24) else LazyListState()
        }
        SideEffect { currentState = listState }
        KeyedScrollRestore(
            listState = listState,
            indexOfKey = { key ->
                (0 until ROW_COUNT).firstOrNull { rowKey(it) == key } ?: -1
            },
            contentSettled = { settled }
        )
        LazyColumn(state = listState) {
            if (loaded) {
                items(ROW_COUNT, key = { rowKey(it) }) { index ->
                    BasicText(
                        text = "Row $index",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    )
                }
            }
        }
    }

    private fun rowKey(index: Int) = "row-$index"

    private companion object {
        const val ENTRY = "entry"
        const val ROW_COUNT = 60
    }
}
