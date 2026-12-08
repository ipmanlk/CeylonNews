package xyz.navinda.ceylonnews.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.VideoLoading

class DataPolicyTest {
    @Test
    fun `images follow the mode and the live metered flag`() {
        assertTrue(
            DataPolicy(images = ImageLoading.Always, metered = true).canLoadImages
        )
        assertTrue(
            DataPolicy(images = ImageLoading.UnmeteredOnly, metered = false).canLoadImages
        )
        assertFalse(
            DataPolicy(images = ImageLoading.UnmeteredOnly, metered = true).canLoadImages
        )
        assertFalse(
            DataPolicy(images = ImageLoading.Never, metered = false).canLoadImages
        )
    }

    @Test
    fun `images wait for the stored choice before using the network`() {
        assertFalse(DataPolicy(images = ImageLoading.Always, ready = false).canLoadImages)
        assertTrue(DataPolicy(images = ImageLoading.Always).canLoadImages)
    }

    @Test
    fun `video keeps article loading by default and taps only when selected`() {
        assertFalse(DataPolicy().videoNeedsTap)
        assertFalse(DataPolicy(video = VideoLoading.WithArticle).videoNeedsTap)
        assertTrue(DataPolicy(video = VideoLoading.TapToLoad).videoNeedsTap)
        assertTrue(DataPolicy(video = VideoLoading.WithArticle, ready = false).videoNeedsTap)
    }
}
