package xyz.navinda.ceylonnews.ingest.recipe

import com.google.re2j.Pattern
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.text.BodyCleaner
import xyz.navinda.ceylonnews.ingest.engine.text.TextOps
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList

/** The shared word, defaults and special tables, and every phrase they remove. */
class SharedContentTest {
    private val rawWords: Map<String, JsonObject> = LANGUAGES.associateWith { language ->
        parse(testResource("/words/$language.json")).jsonObject
    }
    private val tables: Map<String, WordTable> = rawWords.mapValues { (_, raw) ->
        WordTable.fromJson(raw)
    }
    private val merged: Map<String, WordTable> = LANGUAGES.associateWith { language ->
        WordTable.combine(tables.getValue("en"), tables.getValue(language))
    }
    private val defaults = parse(testResource("/defaults.json")).jsonObject

    @Test
    fun `every phrase pattern removes its invented sentence and leaves ordinary news alone`() {
        for (language in LANGUAGES) {
            val ordinary = ORDINARY.getValue(language)
            val phrases = rawWords.getValue(language).getValue("phrases").jsonObject
            assertEquals(PHRASES, phrases.keys)
            for (name in PHRASES) {
                val patterns = phrases.getValue(name).jsonArray.map { it.text() }
                val samples = PHRASE_CASES.getValue(language).getValue(name)
                assertEquals("$language $name samples", patterns.size, samples.size)
                patterns.forEachIndexed { index, source ->
                    assertTrue(
                        "$language $name pattern $source matches ${samples[index]}",
                        matches(source, samples[index])
                    )
                    assertFalse(
                        "$language $name pattern $source touched ordinary news",
                        matches(source, ordinary)
                    )
                }
            }
        }
    }

    @Test
    fun `the phrase lists clean their sample blocks in every language`() {
        val clean = RecipeJson.format.decodeFromJsonElement(
            Clean.serializer(),
            defaults.getValue("article").jsonObject.getValue("clean")
        )
        for (language in LANGUAGES) {
            val ordinary = ORDINARY.getValue(language)
            val words = merged.getValue(language)
            val cases = PHRASE_CASES.getValue(language)
            for (sample in cases.getValue("promo")) {
                assertCleaned(language, "promo", ordinary, sample, clean, words)
            }
            for (sample in cases.getValue("tags")) {
                assertCleaned(language, "tags", ordinary, sample, clean, words)
            }
            for (sample in cases.getValue("read_more")) {
                assertCleaned(language, "read_more", ordinary, sample, clean, words)
            }
            for (sample in cases.getValue("legal")) {
                assertCleaned(language, "legal", ordinary, sample, clean, words)
            }
            val result = BodyCleaner.clean("<p>$ordinary</p>", clean, words)
            assertEquals("$language ordinary news", ordinary, result.text)
            assertFalse(result.failed)
        }
    }

    @Test
    fun `promo phrases leave ordinary sentences that start with promo words alone`() {
        val clean = RecipeJson.format.decodeFromJsonElement(
            Clean.serializer(),
            defaults.getValue("article").jsonObject.getValue("clean")
        )
        for (language in LANGUAGES) {
            val ordinary = ORDINARY.getValue(language)
            val sentence = PROMO_ORDINARY.getValue(language)
            val words = merged.getValue(language)
            val patterns = rawWords.getValue(language).getValue("phrases").jsonObject
                .getValue("promo").jsonArray.map { it.text() }
            for (pattern in patterns) {
                assertFalse(
                    "$language promo $pattern touched ordinary sentence $sentence",
                    matches(pattern, sentence)
                )
            }
            val result = BodyCleaner.clean(
                "<p>$ordinary</p><p>$sentence</p>",
                clean,
                words
            )
            assertEquals(
                "$language ordinary sentence with promo words",
                "$ordinary $sentence",
                result.text
            )
            assertFalse(result.failed)
        }
    }

    @Test
    fun `the native phrase tables are marked for review`() {
        for (language in listOf("si", "ta")) {
            val note = rawWords.getValue(language)["note"]?.jsonPrimitive?.contentOrNull
                ?: error("$language needs a review note")
            assertTrue(note, note.contains("Native speaker check needed"))
        }
    }

    @Test
    fun `defaults remove template placeholders, counters and the post footer`() {
        val card = RecipeJson.format.decodeFromJsonElement(
            Card.serializer(),
            defaults.getValue("card")
        )
        assertEquals(RecipeDefaults.CARD_TITLE, card.title)
        assertEquals(RecipeDefaults.CARD_EXCERPT, card.excerpt)
        val clean = RecipeJson.format.decodeFromJsonElement(
            Clean.serializer(),
            defaults.getValue("article").jsonObject.getValue("clean")
        )
        assertEquals(RecipeDefaults.CLEAN, clean)
        val note = defaults["note"]?.jsonPrimitive?.contentOrNull.orEmpty()
        assertTrue(note, note.contains("{{…}}"))
        assertTrue(note, note.contains("appeared first on"))
        assertTrue(note, note.contains("must not copy"))

        val ordinary = ORDINARY.getValue("en")
        val titleTemplate = "Cabinet approves {{budget}} plan."
        assertEquals("Cabinet approves plan.", TextOps.apply(card.title, titleTemplate).text)
        assertEquals(ordinary, TextOps.apply(card.title, ordinary).text)
        val titleCounter = "Cabinet approves budget - 1,204 views"
        assertEquals("Cabinet approves budget", TextOps.apply(card.title, titleCounter).text)
        val excerptTemplate = "Cabinet approves {{budget}} plan."
        assertEquals("Cabinet approves plan.", TextOps.apply(card.excerpt, excerptTemplate).text)
        assertEquals(ordinary, TextOps.apply(card.excerpt, ordinary).text)
        val excerptAttribution =
            "Cabinet approves plan. The post Cabinet approves plan appeared first on Example News."
        assertEquals(
            "Cabinet approves plan.",
            TextOps.apply(card.excerpt, excerptAttribution).text
        )

        val bodyTemplate = BodyCleaner.clean(
            "<p>$titleTemplate</p>",
            clean,
            tables.getValue("en")
        )
        assertEquals("Cabinet approves plan.", bodyTemplate.text)
        val trailing = BodyCleaner.clean(
            "<p>$ordinary</p><p>The post Cabinet approves plan appeared first on Example News.</p>",
            clean,
            tables.getValue("en")
        )
        assertEquals(ordinary, trailing.text)
        val ordinaryBody = BodyCleaner.clean("<p>$ordinary</p>", clean, tables.getValue("en"))
        assertEquals(ordinary, ordinaryBody.text)
    }

    @Test
    fun `every removed class word matches as a whole part and spares the article`() {
        val clean = RecipeJson.format.decodeFromJsonElement(
            Clean.serializer(),
            defaults.getValue("article").jsonObject.getValue("clean")
        )
        val ordinary = ORDINARY.getValue("en")
        for (word in clean.removeWords) {
            val html = """<div class="$word-box">chrome</div><p>$ordinary</p>"""
            val result = BodyCleaner.clean(html, clean, tables.getValue("en"))
            assertEquals("remove word $word", ordinary, result.text)
        }
    }

    @Test
    fun `bot checks recognise every marker page and spare an ordinary page`() {
        val raw = parse(testResource("/tables/bot-checks.json")).jsonObject
        val bot = BotChecks.fromElement(raw)
        assertEquals(BOT_FIELDS, raw.keys)
        for (field in BOT_FIELDS) {
            val patterns = raw.getValue(field).jsonArray.map { it.text() }
            val samples = BOT_CASES.getValue(field)
            assertEquals("bot-checks $field samples", patterns.size, samples.size)
            patterns.forEachIndexed { index, source ->
                val sample = samples[index]
                assertTrue("$field $source matches $sample", matches(source, sample))
                assertFalse(
                    "$field $source touched ordinary news",
                    matches(source, ORDINARY.getValue("en"))
                )
                val single = when (field) {
                    "title" -> BotChecks(title = listOf(RecipePattern(source)))
                    "text" -> BotChecks(text = listOf(RecipePattern(source)))
                    else -> BotChecks(script = listOf(RecipePattern(source)))
                }
                assertTrue(
                    "$field $source should mark its page",
                    single.matches(botPage(field, sample))
                )
            }
        }
        assertEquals(
            listOf(
                "(?i)^just\\s+a\\s+moment\\.*(?:\\s*\\|\\s*cloudflare)?$",
                "(?i)^attention\\s+required!?\\.*(?:\\s*\\|\\s*cloudflare)?$",
                "(?i)^checking\\s+your\\s+browser\\.*(?:\\s*\\|\\s*cloudflare)?$",
                "(?i)^verify\\s+you\\s+are\\s+human\\.*(?:\\s*\\|\\s*cloudflare)?$"
            ),
            bot.title.map { it.source }
        )
        assertFalse(bot.matches(ORDINARY_PAGE))
        assertEquals(BotChecks(), BotChecks.fromJson("{not json"))
        assertEquals(BotChecks(), BotChecks.fromElement(parse("""{"title":["("]}""")))
    }

    @Test
    fun `bot checks ignore markers that normal pages share`() {
        val bot = BotChecks.fromElement(
            parse(testResource("/tables/bot-checks.json")).jsonObject
        )
        val cloudflare = """
            <html>
              <head>
                <title>Kandy library opens to the public</title>
                <script>window.__CF${'$'}cv${'$'}params = {r: 'abc'};</script>
                <script>var loader = "/cdn-cgi/challenge-platform/h/b/orchestrate";</script>
              </head>
              <body><p>Residents opened a new public library on Monday morning.</p></body>
            </html>
        """.trimIndent()
        assertFalse(bot.matches(cloudflare))
        val incapsula = """
            <html>
              <head>
                <title>Kandy library opens to the public</title>
                <script>var _incapsula_resource = {};</script>
              </head>
              <body><p>Residents opened a new public library on Monday morning.</p></body>
            </html>
        """.trimIndent()
        assertFalse(bot.matches(incapsula))
    }

    @Test
    fun `bot checks match titles only as a whole`() {
        val bot = BotChecks.fromElement(
            parse(testResource("/tables/bot-checks.json")).jsonObject
        )
        val headline = """
            <html>
              <head><title>Just a moment of silence at the parliament</title></head>
              <body><p>Lawmakers stood for a minute.</p></body>
            </html>
        """.trimIndent()
        assertFalse(bot.matches(headline))
        assertTrue(bot.matches(botPage("title", "Just a moment... | Cloudflare")))
        assertTrue(bot.matches(botPage("title", "Attention Required! | Cloudflare")))
    }

    @Test
    fun `bot checks spare long articles that quote or script a check`() {
        val bot = BotChecks.fromElement(
            parse(testResource("/tables/bot-checks.json")).jsonObject
        )
        val body = "Residents of Kandy opened a new public library on Monday morning. ".repeat(30)
        val article = """
            <html>
              <head>
                <title>A library opens in Kandy</title>
                <script>window._cf_chl_opt = {};</script>
              </head>
              <body>
                <p>$body</p>
                <p>An official said, "Please verify you are human" was printed on the form.</p>
              </body>
            </html>
        """.trimIndent()
        assertTrue(Jsoup.parse(article).body().text().length >= 1500)
        assertFalse(bot.matches(article))
    }

    @Test
    fun `bot checks recognise invented challenge pages`() {
        val bot = BotChecks.fromElement(
            parse(testResource("/tables/bot-checks.json")).jsonObject
        )
        assertTrue(
            bot.matches(
                """
                <html><head><title>Just a moment...</title></head>
                <body><p>Checking your browser before accessing the site.</p></body></html>
                """.trimIndent()
            )
        )
        assertTrue(
            bot.matches(
                """
                <html><head><title>Attention Required! | Cloudflare</title></head>
                <body></body></html>
                """.trimIndent()
            )
        )
        assertTrue(
            bot.matches(
                """
                <html><head><title>Service notice</title></head>
                <body><p>Please verify you are human to continue.</p></body></html>
                """.trimIndent()
            )
        )
        assertTrue(
            bot.matches(
                """
                <html><head><title>Loading</title></head>
                <body><script>window._cf_chl_opt = {};</script></body></html>
                """.trimIndent()
            )
        )
    }

    @Test
    fun `the ad host table is read as bundled, wrapped and as a bare list`() {
        val raw = parse(testResource("/tables/ad-hosts.json"))
        val expected = setOf(
            "doubleclick.net",
            "googlesyndication.com",
            "google-analytics.com",
            "adservice.google.com",
            "taboola.com",
            "outbrain.com",
            "criteo.com"
        )
        assertTrue(raw is JsonArray)
        assertEquals(expected, raw.jsonArray.map { it.text() }.toSet())
        assertEquals(expected, AdHostList.fromElement(raw))
        assertEquals(expected, AdHostList.fromJson(testResource("/tables/ad-hosts.json")))
        val wrapped = JsonObject(mapOf("hosts" to raw))
        assertEquals(expected, AdHostList.fromElement(wrapped))
        assertTrue(AdHostList.fromElement(parse("\"bad\"")).isEmpty())
        assertTrue(AdHostList.fromElement(parse("""{"hosts":["Bad Host"]}""")).isEmpty())
    }

    @Test
    fun `the signed bundle carries the shared tables to the app consumers`() {
        val accepted = testRead(bundleBytes(testBundle))
        assertTrue(accepted.toString(), accepted is BundleRead.Accepted)
        val result = accepted as BundleRead.Accepted
        assertTrue(result.refused.toString(), result.refused.isEmpty())
        val bot = BotChecks.fromTables(result.tables)
        assertTrue(bot.matches(botPage("title", "Just a moment...")))
        assertFalse(bot.matches(ORDINARY_PAGE))
        assertEquals(
            setOf("doubleclick.net", "taboola.com"),
            AdHostList.fromTables(result.tables).intersect(setOf("doubleclick.net", "taboola.com"))
        )
    }

    private fun assertCleaned(
        language: String,
        list: String,
        ordinary: String,
        sample: String,
        clean: Clean,
        words: WordTable
    ) {
        val html = if (list == "promo" || list == "tags" || list == "legal") {
            "<p>$ordinary</p><p>$sample</p>"
        } else {
            "<p>$sample</p><p>$ordinary</p>"
        }
        val result = BodyCleaner.clean(html, clean, words)
        assertEquals("$language $list should remove $sample", ordinary, result.text)
        assertFalse(result.failed)
    }

    private fun matches(source: String, text: String): Boolean =
        runCatching { Pattern.compile(source).matcher(text).find() }.getOrDefault(false)

    private fun botPage(field: String, sample: String): String = when (field) {
        "title" -> "<html><head><title>$sample</title></head><body><p>Page</p></body></html>"

        "text" -> "<html><head><title>Example</title></head><body><p>$sample</p></body></html>"

        else ->
            "<html><head><title>Example</title></head>" +
                "<body><script>$sample</script></body></html>"
    }

    private fun parse(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun JsonElement.text(): String =
        (this as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            ?: error("expected text but found $this")

    private companion object {
        val LANGUAGES = listOf("en", "si", "ta")
        val PHRASES = setOf("promo", "tags", "read_more", "related", "legal")
        val BOT_FIELDS = setOf("title", "text", "script")

        val ORDINARY = mapOf(
            "en" to "Residents of Kandy opened a new public library on Monday morning.",
            "si" to "මහනුවර ජනතාව අද උදෑසන නව පුස්තකාලයක් විවෘත කළහ.",
            "ta" to "கண்டி மக்கள் இன்று காலை புதிய நூலகத்தைத் திறந்தனர்."
        )

        val PROMO_ORDINARY = mapOf(
            "en" to "Subscribe to our newsletter is the message printed on posters " +
                "across the town.",
            "si" to "ලියාපදිංචි වන්නට අපේක්ෂා කරන සිසුන් " +
                "සිය ලේඛන ඉදිරිපත් කළ යුතුය.",
            "ta" to "பதிவு செய்ய விரும்புவோர் தங்கள் ஆவணங்களை " +
                "மாவட்ட செயலகத்தில் சமர்ப்பிக்க வேண்டும்."
        )

        val PHRASE_CASES = mapOf(
            "en" to mapOf(
                "promo" to listOf("Join our WhatsApp channel for updates"),
                "tags" to listOf("Tags: economy, transport"),
                "read_more" to listOf(
                    "Read more",
                    "Read more: Cabinet budget explained",
                    "Click here to continue",
                    "Tap to read more",
                    "For more, click here",
                    "Read more here",
                    "Read the full story"
                ),
                "related" to listOf(
                    "Related stories",
                    "You may also like: Budget analysis",
                    "Recommended for you",
                    "Most read stories",
                    "Popular stories",
                    "Trending now",
                    "Latest news updates",
                    "Top stories",
                    "More stories",
                    "Leave a comment",
                    "Share this article",
                    "Subscribe to our newsletter",
                    "Download our app now",
                    "Follow us on WhatsApp"
                ),
                "legal" to listOf("© 2026 Example News")
            ),
            "si" to mapOf(
                "promo" to listOf("දායක වන්න"),
                "tags" to listOf("ටැග්: ක්‍රීඩා"),
                "read_more" to listOf(
                    "තවත් කියවන්න",
                    "මෙතැන ක්ලික් කරන්න",
                    "මෙතන ක්ලික් කරන්න",
                    "සම්පූර්ණ පුවත කියවන්න",
                    "තවත් කියවන්න: කණ්ඩායම"
                ),
                "related" to listOf(
                    "අදාළ පුවත්",
                    "ඔබට කැමති විය හැකි",
                    "වැඩිපුරම කියවන පුවත්",
                    "නවතම පුවත්",
                    "ජනප්‍රිය පුවත්",
                    "අදහස් දක්වන්න",
                    "මෙම ලිපිය බෙදාගන්න",
                    "අපගේ යෙදුම බාගන්න",
                    "අපව අනුගමනය කරන්න"
                ),
                "legal" to listOf("© 2026 උදාහරණ")
            ),
            "ta" to mapOf(
                "promo" to listOf("சந்தா செய்யவும்"),
                "tags" to listOf("குறிச்சொற்கள்: விளையாட்டு"),
                "read_more" to listOf(
                    "மேலும் படிக்க",
                    "இங்கே கிளிக் செய்யவும்",
                    "முழு செய்தியையும் படிக்க",
                    "மேலும் படிக்க: கட்டுரை",
                    "தொடர்ந்து படிக்க: கட்டுரை"
                ),
                "related" to listOf(
                    "தொடர்புடைய செய்திகள்",
                    "நீங்களும் விரும்பலாம்",
                    "அதிகம் படிக்கப்பட்டவை",
                    "சமீபத்திய செய்திகள்",
                    "பிரபலமான செய்திகள்",
                    "கருத்து தெரிவிக்கவும்",
                    "இந்த கட்டுரையை பகிரவும்",
                    "எங்கள் செயலியை பதிவிறக்கவும்",
                    "எங்களை பின்தொடரவும்"
                ),
                "legal" to listOf("© 2026 எடுத்துக்காட்டு")
            )
        )

        val BOT_CASES = mapOf(
            "title" to listOf(
                "Just a moment...",
                "Attention Required! | Cloudflare",
                "Checking your browser",
                "Verify you are human"
            ),
            "text" to listOf(
                "Checking your browser before accessing the site.",
                "Please verify you are human to continue.",
                "Please enable JavaScript and cookies to continue.",
                "You will be redirected once the validation is complete."
            ),
            "script" to listOf(
                "window.__cf-chl-abc = true;",
                "window._cf_chl_opt = {}",
                "var sucuri_cloudproxy_js = true;",
                "window.__cf_chl_tk = 'value';"
            )
        )

        val ORDINARY_PAGE = """
            <html>
              <head><title>Cabinet approves the new budget</title></head>
              <body>
                <p>Residents of Kandy opened a new public library on Monday morning.</p>
                <script>window.dataLayer = [];</script>
              </body>
            </html>
        """.trimIndent()
    }
}
