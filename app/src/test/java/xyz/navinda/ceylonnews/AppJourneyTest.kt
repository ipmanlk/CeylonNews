package xyz.navinda.ceylonnews

import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.test.ext.junit.runners.AndroidJUnit4
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.runFirstDay
import xyz.navinda.ceylonnews.testing.testGraph

/** A reader's first day on the real graph, in English, Sinhala and Tamil. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class AppJourneyTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `a reader's first day works in English`() = firstDay(FakeStories.English)

    @Test
    fun `a reader's first day works in Sinhala`() = firstDay(FakeStories.Sinhala)

    @Test
    fun `a reader's first day works in Tamil`() = firstDay(FakeStories.Tamil)

    private fun firstDay(stories: FakeStories) = bounded {
        testGraph().runFirstDay(stories)
    }
}
