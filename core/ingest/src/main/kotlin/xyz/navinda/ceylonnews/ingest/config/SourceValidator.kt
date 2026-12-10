package xyz.navinda.ceylonnews.ingest.config

import java.net.URI
import java.nio.charset.Charset
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.select.QueryParser

/**
 * Checks every source before it is bundled. The build task and the app both run
 * this, so a bundle that passes in CI cannot fail only on a device.
 */
object SourceValidator {
    private val kebabCase = Regex("^[a-z][a-z0-9]*(-[a-z0-9]+)*$")
    private val duration = Regex("^\\d+(ms|s|m|h)$")
    val supportedLanguageCodes = setOf("en", "si", "ta")
    private val keyId = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val bareHost = Regex(
        "^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$"
    )
    private val attributeName = Regex("^[A-Za-z][A-Za-z0-9_:.-]{0,63}$")
    private val textRuleTypes = setOf(
        ValidationRuleType.Contains,
        ValidationRuleType.NotContains,
        ValidationRuleType.Equals,
        ValidationRuleType.NotEquals
    )

    fun validate(bundle: SourceBundle): List<String> {
        val errors = mutableListOf<String>()
        if (bundle.schemaVersion != 1) {
            errors += "schema_version must be 1, got ${bundle.schemaVersion}"
        }
        if (bundle.bundleVersion < 1) {
            errors += "bundle_version must be positive"
        }
        if (!keyId.matches(bundle.keyId)) {
            errors += "key_id must contain only letters, digits, dot, underscore or hyphen"
        }
        if (runCatching { Instant.parse(bundle.publishedAt) }.isFailure) {
            errors += "published_at must be an ISO-8601 UTC timestamp"
        }
        if (bundle.sources.isEmpty()) {
            errors += "bundle has no sources"
        }

        val seenIds = mutableSetOf<String>()
        bundle.sources.forEachIndexed { index, source ->
            val prefix = "sources[$index]"
            if (!kebabCase.matches(source.id)) {
                errors += "$prefix.id ${source.id.ifBlank { "(empty)" }} is not kebab-case"
            }
            if (!seenIds.add(source.id)) {
                errors += "$prefix.id ${source.id} is duplicated"
            }
            if (source.name.isBlank()) {
                errors += "$prefix.name is required"
            }
            if (source.revision <= 0) {
                errors += "$prefix.revision must be positive"
            }
            if (source.homepage != null && !isHttpsUrl(source.homepage)) {
                errors += "$prefix.homepage must be an https URL"
            }
            validateZone("$prefix.timezone", source.timezone, errors)
            source.robots.crawlDelay?.let { delay ->
                if (!duration.matches(delay)) {
                    errors += "$prefix.robots.crawl_delay must look like 2s or 500ms"
                }
            }
            if (source.languages.isEmpty()) {
                errors += "$prefix.languages must not be empty"
            }

            val seenLanguages = mutableSetOf<String>()
            source.languages.forEachIndexed { languageIndex, language ->
                val languagePrefix = "$prefix.languages[$languageIndex]"
                if (language.language !in supportedLanguageCodes) {
                    errors += "$languagePrefix.language must be one of en, si, ta"
                }
                if (!seenLanguages.add(language.language)) {
                    errors += "$languagePrefix.language ${language.language} is duplicated"
                }
                if ((
                        language.discovery.browser || language.extraction.browser ||
                            language.archive.transport == ArchiveTransport.Browser
                        ) &&
                    language.siteHost.isNullOrBlank()
                ) {
                    errors += "$languagePrefix.site_host is required for browser rendering"
                }
                if (language.maxItems !in 1..20) {
                    errors += "$languagePrefix.max_items must be between 1 and 20"
                }
                if (language.headItems !in 1..language.maxItems) {
                    errors += "$languagePrefix.head_items must be between 1 and max_items"
                }
                if (language.refreshMinutes !in 15..1440) {
                    errors += "$languagePrefix.refresh_minutes must be between 15 and 1440"
                }
                language.timezone?.let { validateZone("$languagePrefix.timezone", it, errors) }
                language.siteHost?.let { siteHost ->
                    if (!bareHost.matches(siteHost)) {
                        errors += "$languagePrefix.site_host must be a bare lowercase domain"
                    } else {
                        val (registrableHost, checked) = registrableDomain(
                            "https://$siteHost"
                        )
                        if (checked && registrableHost == null) {
                            errors +=
                                "$languagePrefix.site_host must be a registrable domain, not an IP or public suffix"
                        } else if (registrableHost != null) {
                            val discoveryHost = runCatching { URI(language.discovery.url).host }
                                .getOrNull()
                                ?.lowercase()
                            if (discoveryHost != null && discoveryHost != siteHost &&
                                !discoveryHost.endsWith(".$siteHost")
                            ) {
                                errors +=
                                    "$languagePrefix.site_host must contain the discovery host"
                            }
                        }
                    }
                }
                language.dateFormats.forEach { pattern ->
                    if (pattern.length > 64) {
                        errors += "$languagePrefix.date_formats entry is longer than 64 characters"
                    } else {
                        runCatching {
                            DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)
                        }.onFailure {
                            errors +=
                                "$languagePrefix.date_formats entry is not a valid pattern: $pattern"
                        }
                    }
                }
                language.zoneAbbreviations.forEach { (abbreviation, offset) ->
                    if (abbreviation.isBlank() || abbreviation.length > 8) {
                        errors += "$languagePrefix.zone_abbreviations key must be 1-8 characters"
                    }
                    runCatching { java.time.ZoneOffset.of(offset) }.onFailure {
                        errors +=
                            "$languagePrefix.zone_abbreviations value is not an offset: $offset"
                    }
                }
                validateDiscovery(languagePrefix, language.discovery, errors)
                validateArchiveRules(languagePrefix, language, errors)
                validateExtraction(languagePrefix, language.extraction, errors)
                validateValidation(languagePrefix, language.validation, errors)
                validateTransformation(languagePrefix, language.transformation, errors)
                language.qualityGate?.let { gate ->
                    if (!gate.disabled) {
                        gate.minTextLength?.let {
                            if (it <=
                                0
                            ) {
                                errors +=
                                    "$languagePrefix.quality_gate.min_text_length must be positive"
                            }
                        }
                        gate.maxLinkDensity?.let {
                            if (it !in
                                0.0..1.0
                            ) {
                                errors +=
                                    "$languagePrefix.quality_gate.max_link_density must be between 0 and 1"
                            }
                        }
                    }
                }
            }
        }
        return errors
    }

    private fun validateDiscovery(
        prefix: String,
        discovery: DiscoveryConfig,
        errors: MutableList<String>
    ) {
        if (!isHttpsUrl(discovery.url)) {
            errors += "$prefix.discovery.url must be an https URL"
        }
        discovery.charset?.takeUnless { runCatching { Charset.forName(it) }.isSuccess }
            ?.let { errors += "$prefix.discovery.charset must be a supported charset" }
        val discoveryUrl = discovery.url.toHttpUrlOrNull()
        if (discoveryUrl != null) {
            val (domain, checked) = registrableDomain(discovery.url)
            if (checked && domain == null) {
                errors += "$prefix.discovery.url must use a registrable public domain"
            }
        }
        if (discovery.type == DiscoveryType.Html && discovery.linkSelectors.isEmpty()) {
            errors += "$prefix.discovery.link_selectors is required for html discovery"
        }
        discovery.linkSelectors.forEach {
            validateSelector("$prefix.discovery.link_selectors", it, errors)
        }
        discovery.item?.let { item ->
            item.titleSelector?.let {
                validateSelector("$prefix.discovery.item.title_selector", it, errors)
            }
            item.excerptSelector?.let {
                validateSelector("$prefix.discovery.item.excerpt_selector", it, errors)
            }
            item.imageSelector?.let {
                validateSelector("$prefix.discovery.item.image_selector", it, errors)
            }
            item.timestampSelector?.let {
                validateSelector("$prefix.discovery.item.timestamp_selector", it, errors)
            }
            item.timestampAttribute?.let {
                if (!attributeName.matches(it)) {
                    errors +=
                        "$prefix.discovery.item.timestamp_attribute is not an attribute name"
                }
            }
        }
        discovery.thumbnailListing?.let { listing ->
            if (!isHttpsUrl(listing.url)) {
                errors += "$prefix.discovery.thumbnail_listing.url must be an https URL"
            }
            val listingDomain = registrableDomain(listing.url).first
            val discoveryDomain = registrableDomain(discovery.url).first
            if (listingDomain != null && discoveryDomain != null &&
                listingDomain != discoveryDomain
            ) {
                errors +=
                    "$prefix.discovery.thumbnail_listing.url must share the discovery domain"
            }
            validateSelector(
                "$prefix.discovery.thumbnail_listing.link_selector",
                listing.linkSelector,
                errors
            )
            if (listing.linkSelector.isBlank()) {
                errors += "$prefix.discovery.thumbnail_listing.link_selector is required"
            }
            listing.imageSelector?.let {
                validateSelector(
                    "$prefix.discovery.thumbnail_listing.image_selector",
                    it,
                    errors
                )
            }
            listing.imageAttribute?.let {
                if (!attributeName.matches(it)) {
                    errors +=
                        "$prefix.discovery.thumbnail_listing.image_attribute is not an attribute name"
                }
            }
        }
        discovery.urlRules.forEachIndexed { index, rule ->
            val rulePrefix = "$prefix.discovery.url_rules[$index]"
            if (rule.type == UrlRuleType.FilterRegex) {
                if (rule.value.isEmpty()) {
                    errors += "$rulePrefix.value is required for filter_regex"
                } else {
                    validateRegex("$rulePrefix.value", rule.value, errors)
                }
            }
            if (rule.type == UrlRuleType.RegexReplace) {
                if (rule.pattern.isEmpty()) {
                    errors += "$rulePrefix.pattern is required for regex_replace"
                } else {
                    validateRegex("$rulePrefix.pattern", rule.pattern, errors)
                }
            }
            if (rule.type == UrlRuleType.Prepend && rule.value.isBlank()) {
                errors += "$rulePrefix.value is required for prepend"
            }
        }
    }

    private fun validateExtraction(
        prefix: String,
        extraction: ExtractionConfig,
        errors: MutableList<String>
    ) {
        extraction.content.scopeSelector?.let {
            validateSelector("$prefix.extraction.scope_selector", it, errors)
        }
        extraction.content.titleSelector?.let {
            validateSelector("$prefix.extraction.title_selector", it, errors)
        }
        extraction.content.pruneSelector?.let {
            validateSelector("$prefix.extraction.prune_selector", it, errors)
        }
        extraction.content.imageSelector?.let {
            validateSelector("$prefix.extraction.image_selector", it, errors)
        }
        extraction.content.dismissSelectors.forEach {
            validateSelector("$prefix.extraction.dismiss_selectors", it, errors)
        }
        extraction.allowScripts.forEach { host ->
            if (!isRegistrableHost(host)) {
                errors +=
                    "$prefix.extraction.allow_scripts entries must be bare registrable host names"
            }
        }
        extraction.allowXhr.forEach { host ->
            if (!isRegistrableHost(host)) {
                errors +=
                    "$prefix.extraction.allow_xhr entries must be bare registrable host names"
            }
        }
    }

    private fun validateValidation(
        prefix: String,
        validation: ValidationConfig,
        errors: MutableList<String>
    ) {
        (validation.skip + validation.require).forEachIndexed { index, rule ->
            val rulePrefix = "$prefix.validation[$index]"
            if (rule.type == ValidationRuleType.Regex) {
                if (rule.pattern.isEmpty()) {
                    errors += "$rulePrefix.pattern is required for regex"
                } else {
                    validateRegex("$rulePrefix.pattern", rule.pattern, errors)
                }
            }
            if (rule.type in textRuleTypes && rule.value.isEmpty()) {
                errors += "$rulePrefix.value is required for ${rule.type}"
            }
            if (rule.type == ValidationRuleType.MinLength ||
                rule.type == ValidationRuleType.MaxLength
            ) {
                val value = rule.value.toIntOrNull()
                if (value == null) {
                    errors += "$rulePrefix.value must be an integer for ${rule.type}"
                } else if (value < 0) {
                    errors += "$rulePrefix.value must be non-negative for ${rule.type}"
                }
            }
        }
    }

    private fun validateTransformation(
        prefix: String,
        transformation: TransformationConfig,
        errors: MutableList<String>
    ) {
        transformation.replace.forEachIndexed { index, rule ->
            if (rule.regex && rule.pattern.isNotEmpty()) {
                validateRegex(
                    "$prefix.transformation.replace[$index].pattern",
                    rule.pattern,
                    errors
                )
            }
            if (!rule.regex && rule.pattern.isEmpty()) {
                errors += "$prefix.transformation.replace[$index].pattern is required"
            }
        }
    }

    private fun validateSelector(prefix: String, selector: String, errors: MutableList<String>) {
        if (selector.length > 500) {
            errors += "$prefix is longer than 500 characters"
            return
        }
        runCatching {
            QueryParser.parse(selector)
        }.onFailure {
            errors += "$prefix is not a valid selector: ${it.message}"
        }
    }

    private fun validateRegex(prefix: String, pattern: String, errors: MutableList<String>) {
        if (pattern.length > 500) {
            errors += "$prefix is longer than 500 characters"
            return
        }
        runCatching { Re2Regex.validate(pattern) }.onFailure {
            errors += "$prefix is not a valid regex: ${it.message}"
        }
    }

    private fun validateZone(prefix: String, zone: String, errors: MutableList<String>) {
        runCatching { ZoneId.of(zone) }.onFailure {
            errors += "$prefix is not a valid time zone: $zone"
        }
    }

    private fun isHttpsUrl(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        uri.scheme == "https" && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    private fun isRegistrableHost(host: String): Boolean {
        if (!bareHost.matches(host)) return false
        val (domain, checked) = registrableDomain("https://$host")
        return !checked || domain != null
    }
}
