package xyz.navinda.ceylonnews.ingest.engine.block

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTest {
    @Test
    fun `parses every supported provider`() {
        data class Case(
            val name: String,
            val input: String,
            val provider: String,
            val url: String,
            val ok: Boolean
        )

        val cases = listOf(
            Case(
                "youtube embed",
                "https://www.youtube.com/embed/abc12345678?feature=oembed",
                "youtube",
                "https://www.youtube.com/watch?v=abc12345678",
                true
            ),
            Case(
                "youtube nocookie",
                "https://www.youtube-nocookie.com/embed/abc12345678",
                "youtube",
                "https://www.youtube.com/watch?v=abc12345678",
                true
            ),
            Case(
                "youtu.be",
                "https://youtu.be/abc12345678",
                "youtube",
                "https://www.youtube.com/watch?v=abc12345678",
                true
            ),
            Case(
                "facebook plugin",
                "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456",
                "facebook",
                "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fnews%2Fvideos%2F456&show_text=false",
                true
            ),
            Case(
                "facebook reel",
                "https://web.facebook.com/reel/1544813924115389/",
                "facebook",
                "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Freel%2F1544813924115389&show_text=false",
                true
            ),
            Case(
                "facebook watch",
                "https://www.facebook.com/watch/?v=123456",
                "facebook",
                "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Fwatch%3Fv%3D123456&show_text=false",
                true
            ),
            Case(
                "vimeo player",
                "https://player.vimeo.com/video/789",
                "vimeo",
                "https://vimeo.com/789",
                true
            ),
            Case(
                "direct mp4",
                "https://example.com/clip.mp4",
                "",
                "https://example.com/clip.mp4",
                true
            ),
            Case(
                "direct mp4 with query",
                "https://example.com/clip.mp4?token=x",
                "",
                "https://example.com/clip.mp4?token=x",
                true
            ),
            Case(
                "direct m3u8",
                "https://example.com/live/manifest.m3u8",
                "",
                "https://example.com/live/manifest.m3u8",
                true
            ),
            Case(
                "protocol-relative file",
                "//cdn.example.com/clip.mp4",
                "",
                "https://cdn.example.com/clip.mp4",
                true
            ),
            Case("lookalike host", "https://notyoutube.com/embed/abc12345678", "", "", false),
            Case("advertisement iframe", "//www.dianomi.com/smartads.epl?id=3387", "", "", false),
            Case(
                "tracker iframe",
                "https://www.googletagmanager.com/ns.html?id=container",
                "",
                "",
                false
            ),
            Case("image is not video", "https://example.com/photo.jpg", "", "", false),
            Case("page link is not video", "https://example.com/news/today", "", "", false),
            Case("vimeo channel is not video", "https://vimeo.com/channels/news", "", "", false),
            Case("empty", "", "", "", false),
            Case(
                "facebook without permalink",
                "https://www.facebook.com/plugins/video.php",
                "",
                "",
                false
            ),
            Case(
                "facebook plugin with foreign href",
                "https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fexample.com%2Fclip",
                "",
                "",
                false
            ),
            Case(
                "vimeo channel video",
                "https://vimeo.com/channels/staffpicks/789",
                "vimeo",
                "https://vimeo.com/789",
                true
            ),
            Case(
                "vimeo group video",
                "https://vimeo.com/groups/123/videos/456",
                "vimeo",
                "https://vimeo.com/456",
                true
            ),
            Case("vimeo channel page", "https://vimeo.com/channels/news", "", "", false),
            Case("vimeo group page", "https://vimeo.com/groups/123/rules", "", "", false)
        )

        cases.forEach { case ->
            val parsed = Video.parse(case.input)
            if (!case.ok) {
                assertNull(case.name, parsed)
            } else {
                assertTrue(case.name, parsed != null)
                assertEquals(case.name, case.provider, parsed?.provider?.wire)
                assertEquals(case.name, case.url, parsed?.url)
            }
        }
    }

    @Test
    fun `reads a youtube id from every player url`() {
        val cases = listOf(
            "https://www.youtube.com/embed/70cVxeKKGWg" to "70cVxeKKGWg",
            "https://www.youtube.com/embed/70cVxeKKGWg?feature=oembed" to "70cVxeKKGWg",
            "https://www.youtube-nocookie.com/embed/70cVxeKKGWg" to "70cVxeKKGWg",
            "https://www.youtube.com/watch?v=70cVxeKKGWg" to "70cVxeKKGWg",
            "https://www.youtube.com/watch/?v=70cVxeKKGWg" to "70cVxeKKGWg",
            "https://www.youtube.com/live/70cVxeKKGWg?si=abc" to "70cVxeKKGWg",
            "https://www.youtube.com/v/70cVxeKKGWg" to "70cVxeKKGWg",
            "https://www.youtube.com/shorts/70cVxeKKGWg" to "70cVxeKKGWg",
            "https://youtu.be/70cVxeKKGWg" to "70cVxeKKGWg",
            "https://www.youtube.com/watch?feature=share&v=70cVxeKKGWg&t=1m2s" to
                "70cVxeKKGWg",
            "https://www.youtube.com/watch?app=desktop&v=70cVxeKKGWg&si=share" to
                "70cVxeKKGWg",
            "https://www.youtube.com/watch?list=PLrAXtmErZgOeiKm4&v=70cVxeKKGWg&index=4" to
                "70cVxeKKGWg",
            "https://youtu.be/70cVxeKKGWg?si=share&t=30" to "70cVxeKKGWg",
            "https://www.youtube.com/embed/70cVxeKKGWg?autoplay=1&start=30&origin=app" to
                "70cVxeKKGWg",
            "https://www.youtube.com/shorts/70cVxeKKGWg?feature=share" to "70cVxeKKGWg",
            "https://www.youtube.com/v/70cVxeKKGWg?version=3&loop=1" to "70cVxeKKGWg",
            "https://www.youtube.com/e/70cVxeKKGWg?start=15" to "70cVxeKKGWg",
            "https://www.youtube.com/embed?videoId=70cVxeKKGWg&autoplay=1" to
                "70cVxeKKGWg"
        )
        cases.forEach { (input, expected) ->
            assertEquals(input, expected, Video.youTubeVideoId(input))
        }

        listOf(
            "//www.dianomi.com/smartads.epl?id=3387",
            "https://www.googletagmanager.com/ns.html?id=container",
            "https://www.facebook.com/plugins/video.php?href=x",
            "https://player.vimeo.com/video/123",
            "https://www.youtube.com/",
            "https://www.youtube.com/embed/abc123",
            "https://www.youtube.com/embed/abc123456789",
            "",
            "://bad url"
        ).forEach { input ->
            assertNull(input, Video.youTubeVideoId(input))
        }
    }

    @Test
    fun `vimeo keeps the video segment`() {
        assertEquals(
            "https://vimeo.com/789",
            Video.vimeoVideoUrl("https://vimeo.com/channels/staffpicks/789")
        )
        assertEquals(
            "https://vimeo.com/456",
            Video.vimeoVideoUrl("https://vimeo.com/groups/123/videos/456")
        )
        assertNull(Video.vimeoVideoUrl("https://vimeo.com/channels/123"))
        assertNull(Video.vimeoVideoUrl("https://vimeo.com/groups/123"))
    }

    @Test
    fun `direct media needs a known extension`() {
        assertTrue(Video.directVideoUrl("https://example.com/clip.mp4") != null)
        assertTrue(Video.directVideoUrl("https://example.com/clip.webm") != null)
        assertTrue(Video.directVideoUrl("https://example.com/live.m3u8") != null)
        assertFalse(Video.directVideoUrl("https://example.com/photo.jpg") != null)
        assertFalse(Video.directVideoUrl("https://example.com/news/today") != null)
    }
}
