package xyz.navinda.ceylonnews.ingest.config

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceValidatorTest {
    @Test
    fun `a well formed bundle validates`() {
        assertEquals(emptyList<String>(), errors(validBundle()))
    }

    @Test
    fun `schema version and duplicate ids are rejected`() {
        val wrongSchema = validBundle().replace("\"schema_version\": 1", "\"schema_version\": 2")
        assertTrue(errors(wrongSchema).any { it.contains("schema_version") })

        val duplicate = """
            {
              "schema_version": 1,
              "bundle_version": 1,
              "sources": [
                {
                  "id": "bbc",
                  "name": "BBC",
                  "revision": 1,
                  "languages": [
                    {"language": "en", "discovery": {"type": "rss", "url": "https://example.com/feed"}}
                  ]
                },
                {
                  "id": "bbc",
                  "name": "BBC Two",
                  "revision": 1,
                  "languages": [
                    {"language": "en", "discovery": {"type": "rss", "url": "https://example.com/feed2"}}
                  ]
                }
              ]
            }
        """.trimIndent()
        assertTrue(errors(duplicate).any { it.contains("duplicated") })
    }

    @Test
    fun `html discovery needs link selectors`() {
        val missing = validBundle().replace("\"link_selectors\": [\"a\"],", "")
        assertTrue(errors(missing).any { it.contains("link_selectors") })
    }

    @Test
    fun `discovery charset overrides must be supported`() {
        val configured = validBundle().replace(
            "\"url\": \"https://www.bbc.com/news\",",
            "\"url\": \"https://www.bbc.com/news\", \"charset\": \"UTF8\","
        )
        assertEquals(emptyList<String>(), errors(configured))

        val invalid = configured.replace(
            "\"charset\": \"UTF8\"",
            "\"charset\": \"INVALIDCHARSET\""
        )
        assertTrue(errors(invalid).any { it.contains("discovery.charset") })
    }

    @Test
    fun `thumbnail listing url and selectors are validated`() {
        val valid = validBundle().replace(
            "\"link_selectors\": [\"a\"],",
            "\"link_selectors\": [\"a\"], \"thumbnail_listing\": {" +
                "\"url\": \"https://www.bbc.com/latest\", \"link_selector\": \"a[href]\"},"
        )
        assertEquals(emptyList<String>(), errors(valid))

        val crossDomain = valid.replace(
            "https://www.bbc.com/latest",
            "https://example.org/latest"
        )
        assertTrue(errors(crossDomain).any { it.contains("thumbnail_listing") })

        val badSelector = valid.replace(
            "\"link_selector\": \"a[href]\"",
            "\"link_selector\": \"a[\""
        )
        assertTrue(errors(badSelector).any { it.contains("thumbnail_listing.link_selector") })
    }

    @Test
    fun `bad regexes and selectors are rejected`() {
        val badRegex = validBundle().replace(
            "{\"type\": \"filter_prefix\", \"value\": \"/news/articles/\"}",
            "{\"type\": \"filter_regex\", \"value\": \"[\"}"
        )
        val regexErrors = errors(badRegex)
        assertTrue("errors=$regexErrors", regexErrors.any { it.contains("regex") })

        val badSelector = validBundle().replace(
            "\"prune_selector\": \"figure p\"",
            "\"prune_selector\": \"div[\""
        )
        val selectorErrors = errors(badSelector)
        assertTrue("errors=$selectorErrors", selectorErrors.any { it.contains("selector") })
    }

    @Test
    fun `validation and url rules require their match text`() {
        val emptyFilter = validBundle().replace(
            "{\"type\": \"filter_prefix\", \"value\": \"/news/articles/\"}",
            "{\"type\": \"filter_regex\", \"value\": \"\"}"
        )
        assertTrue(
            errors(emptyFilter).any { it.contains("filter_regex") }
        )

        val emptyReplace = validBundle().replace(
            "{\"type\": \"filter_prefix\", \"value\": \"/news/articles/\"}",
            "{\"type\": \"regex_replace\", \"pattern\": \"\"}"
        )
        assertTrue(
            errors(emptyReplace).any { it.contains("regex_replace") }
        )

        val emptyValidation = validBundle().replace(
            "\"validation\": {\"skip\": [], \"require\": []}",
            "\"validation\": {\"skip\": [{\"type\": \"regex\"}], \"require\": []}"
        )
        assertTrue(
            errors(emptyValidation).any { it.contains("pattern is required") }
        )

        val emptyContains = validBundle().replace(
            "\"validation\": {\"skip\": [], \"require\": []}",
            "\"validation\": {\"skip\": [{\"type\": \"contains\"}], \"require\": []}"
        )
        assertTrue(
            errors(emptyContains).any { it.contains("value is required") }
        )
    }

    @Test
    fun `head items fit inside max items`() {
        val bad = validBundle().replace(
            "\"max_items\": 5",
            "\"max_items\": 5, \"head_items\": 6"
        )
        assertTrue(errors(bad).any { it.contains("head_items") })
    }

    @Test
    fun `zone abbreviations are validated`() {
        val bad = validBundle().replace(
            "\"language\": \"en\",",
            "\"language\": \"en\", \"zone_abbreviations\": {\"IST\": \"not-an-offset\"},"
        )
        assertTrue(errors(bad).any { it.contains("zone_abbreviations") })
    }

    @Test
    fun `site host must be a bare parent domain of discovery host`() {
        val valid = validBundle().replace(
            "\"language\": \"en\",",
            "\"language\": \"en\", \"site_host\": \"bbc.com\","
        )
        assertEquals(emptyList<String>(), errors(valid))

        val invalid = valid.replace(
            "\"site_host\": \"bbc.com\"",
            "\"site_host\": \"https://bbc.com/path\""
        )
        assertTrue(errors(invalid).any { it.contains("site_host") })

        val unrelated = valid.replace(
            "\"site_host\": \"bbc.com\"",
            "\"site_host\": \"example.com\""
        )
        assertTrue(errors(unrelated).any { it.contains("site_host") })
    }

    @Test
    fun `site host rejects public suffixes and IP addresses`() {
        val configured = validBundle().replace(
            "\"language\": \"en\",",
            "\"language\": \"en\", \"site_host\": \"bbc.com\","
        )
        val publicSuffix = configured.replace(
            "\"site_host\": \"bbc.com\"",
            "\"site_host\": \"co.uk\""
        )
        val ipAddress = configured.replace(
            "\"site_host\": \"bbc.com\"",
            "\"site_host\": \"127.0.0.1\""
        )

        assertTrue(errors(publicSuffix).any { it.contains("site_host") })
        assertTrue(errors(ipAddress).any { it.contains("site_host") })
    }

    @Test
    fun `discovery url rejects public suffixes and IP addresses`() {
        val publicSuffix = validBundle().replace(
            "https://www.bbc.com/news",
            "https://co.uk/news"
        )
        val ipAddress = validBundle().replace(
            "https://www.bbc.com/news",
            "https://127.0.0.1/news"
        )

        assertTrue(errors(publicSuffix).any { it.contains("discovery.url") })
        assertTrue(errors(ipAddress).any { it.contains("discovery.url") })
    }

    @Test
    fun `browser pipelines require a site host`() {
        val browser = validBundle().replace(
            "\"type\": \"html\",",
            "\"type\": \"html\", \"browser\": true,"
        )
        assertTrue(errors(browser).any { it.contains("site_host") })

        val configured = browser.replace(
            "\"language\": \"en\",",
            "\"language\": \"en\", \"site_host\": \"bbc.com\","
        )
        assertEquals(emptyList<String>(), errors(configured))
    }

    @Test
    fun `third party request hosts must be bare domains`() {
        val valid = validBundle().replace(
            "\"content\": {",
            "\"allow_scripts\": [\"cdn.example.com\"], " +
                "\"allow_xhr\": [\"firestore.googleapis.com\"], \"content\": {"
        )
        assertEquals(emptyList<String>(), errors(valid))

        val invalid = valid.replace(
            "firestore.googleapis.com",
            "https://firestore.googleapis.com/v1"
        )
        assertTrue(errors(invalid).any { it.contains("allow_xhr") })

        val publicSuffix = valid.replace("firestore.googleapis.com", "co.uk")
        assertTrue(errors(publicSuffix).any { it.contains("allow_xhr") })
    }

    @Test
    fun `numeric and duration fields are checked`() {
        val badLength = validBundle().replace(
            "\"require\": []",
            "\"require\": [{\"field\": \"body\", \"type\": \"min_length\", \"value\": \"abc\"}]"
        )
        assertTrue(errors(badLength).any { it.contains("min_length") || it.contains("integer") })

        val negativeLength = validBundle().replace(
            "\"require\": []",
            "\"require\": [{\"field\": \"body\", \"type\": \"min_length\", \"value\": \"-5\"}]"
        )
        assertTrue(errors(negativeLength).any { it.contains("non-negative") })

        val badDelay = validBundle().replace(
            "\"robots\": {\"disabled\": false}",
            "\"robots\": {\"disabled\": false, \"crawl_delay\": \"soon\"}"
        )
        assertTrue(errors(badDelay).any { it.contains("crawl_delay") })

        val badGate = validBundle().replace(
            "\"quality_gate\": {\"min_text_length\": 200}",
            "\"quality_gate\": {\"max_link_density\": 1.5}"
        )
        assertTrue(errors(badGate).any { it.contains("max_link_density") })
    }

    @Test
    fun `unknown fields do not parse`() {
        val unknown = validBundle().replace("\"revision\": 1", "\"revision\": 1, \"unknown\": true")
        try {
            SourceBundleLoader.parse(unknown)
            throw AssertionError("expected a SerializationException")
        } catch (expected: SerializationException) {
            // The point is that a newer bundle is not half-read.
        }
    }

    @Test
    fun `archive configuration is validated`() {
        val noneWithoutReason = validBundle().replace(
            "\"archive\": {\"type\": \"none\", \"reason\": \"fixture has no archive\"}",
            "\"archive\": {\"type\": \"none\"}"
        )
        assertTrue(errors(noneWithoutReason).any { it.contains("archive.reason") })

        val rest = validBundle().replace(
            "\"archive\": {\"type\": \"none\", \"reason\": \"fixture has no archive\"}",
            "\"archive\": {\"type\": \"wordpress-rest\", " +
                "\"url\": \"https://www.bbc.com/wp-json/wp/v2/posts\"}"
        )
        assertEquals(emptyList<String>(), errors(rest))

        val wrongDomain = rest.replace(
            "https://www.bbc.com/wp-json/wp/v2/posts",
            "https://example.org/wp-json/wp/v2/posts"
        )
        assertTrue(errors(wrongDomain).any { it.contains("registrable domain") })

        val badPageSize = rest.replace("\"page_size\"", "\"page_size\"")
            .replace(
                "\"type\": \"wordpress-rest\",",
                "\"type\": \"wordpress-rest\", \"page_size\": 5,"
            )
        assertTrue(errors(badPageSize).any { it.contains("page_size") })

        val badCaps = rest.replace(
            "\"type\": \"wordpress-rest\",",
            "\"type\": \"wordpress-rest\", \"max_pages_per_run\": 9,"
        )
        assertTrue(errors(badCaps).any { it.contains("max_pages_per_run") })

        val feedWithoutParam = rest.replace(
            "\"type\": \"wordpress-rest\"",
            "\"type\": \"feed-page\""
        )
        assertTrue(errors(feedWithoutParam).any { it.contains("param is required") })

        val listingWithoutTarget = rest.replace(
            "\"type\": \"wordpress-rest\"",
            "\"type\": \"listing-page\""
        )
        assertTrue(errors(listingWithoutTarget).any { it.contains("path must contain") })

        val offsetRest = validBundle().replace(
            "\"archive\": {\"type\": \"none\", \"reason\": \"fixture has no archive\"}",
            "\"archive\": {\"type\": \"offset-rest\", " +
                "\"url\": \"https://api.bbc.com\", " +
                "\"path\": \"/post/{page}/{page_size}/\", \"first_page\": 0}"
        )
        assertEquals(emptyList<String>(), errors(offsetRest))

        val offsetRestWithoutTokens = offsetRest.replace(
            "/post/{page}/{page_size}/",
            "/post/latest/"
        )
        assertTrue(errors(offsetRestWithoutTokens).any { it.contains("path must contain") })

        val browserArchive = rest.replace(
            "\"type\": \"wordpress-rest\"",
            "\"type\": \"listing-page\", \"transport\": \"browser\", " +
                "\"path\": \"/page/{page}/\""
        )
        assertTrue(errors(browserArchive).any { it.contains("site_host") })
    }

    private fun errors(json: String): List<String> =
        SourceValidator.validate(SourceBundleLoader.parse(json))

    private fun validBundle(): String = """
        {
          "schema_version": 1,
          "bundle_version": 1,
          "sources": [
            {
              "id": "bbc",
              "name": "BBC",
              "homepage": "https://www.bbc.com",
              "revision": 1,
              "robots": {"disabled": false},
              "languages": [
                {
                  "language": "en",
                  "max_items": 5,
                  "discovery": {
                    "type": "html",
                    "url": "https://www.bbc.com/news",
                    "link_selectors": ["a"],
                    "url_rules": [
                      {"type": "filter_prefix", "value": "/news/articles/"},
                      {"type": "prepend", "value": "https://www.bbc.com", "condition": "if_relative"}
                    ]
                  },
                  "extraction": {
                    "content": {
                      "prune_selector": "figure p",
                      "scope_selector": "article"
                    }
                  },
                  "validation": {"skip": [], "require": []},
                  "transformation": {"replace": [], "normalize": {}},
                  "quality_gate": {"min_text_length": 200},
                  "archive": {"type": "none", "reason": "fixture has no archive"}
                }
              ]
            }
          ]
        }
    """.trimIndent()
}
