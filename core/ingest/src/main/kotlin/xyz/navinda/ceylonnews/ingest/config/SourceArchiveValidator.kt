package xyz.navinda.ceylonnews.ingest.config

import java.net.URI
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Validates the optional archive block of one language pipeline. */
private val archiveParam = Regex("^[a-z][a-z0-9_-]{0,31}$")
private val archiveField = Regex("^[a-z_]{1,32}$")
private const val PAGE_TOKEN = "{page}"
private const val PAGE_SIZE_TOKEN = "{page_size}"

internal fun validateArchiveRules(
    prefix: String,
    language: SourceLanguage,
    errors: MutableList<String>
) {
    val archive = language.archive
    val archivePrefix = "$prefix.archive"
    if (archive.type == ArchiveType.None) {
        when {
            archive.reason.isNullOrBlank() ->
                errors += "$archivePrefix.reason is required when archive.type is none"

            archive.reason.length > 120 ->
                errors += "$archivePrefix.reason must be 120 characters or fewer"
        }
        return
    }
    val url = archive.url
    if (url.isNullOrBlank()) {
        errors += "$archivePrefix.url is required for ${archive.type}"
    } else if (!isHttpsUrl(url)) {
        errors += "$archivePrefix.url must be an https URL"
    } else {
        val (archiveDomain, archiveChecked) = registrableDomain(url)
        if (archiveChecked && archiveDomain == null) {
            errors += "$archivePrefix.url must use a registrable public domain"
        } else if (archiveDomain != null) {
            val (discoveryDomain, _) = registrableDomain(language.discovery.url)
            if (discoveryDomain != null && discoveryDomain != archiveDomain) {
                errors += "$archivePrefix.url must share the discovery registrable domain"
            }
        }
    }
    if (archive.pageSize !in 10..100) {
        errors += "$archivePrefix.page_size must be between 10 and 100"
    }
    if (archive.maxPagesPerRun !in 1..3) {
        errors += "$archivePrefix.max_pages_per_run must be between 1 and 3"
    }
    if (archive.maxAgeDays !in 1..3650) {
        errors += "$archivePrefix.max_age_days must be between 1 and 3650"
    }
    val firstPageRange = if (archive.type == ArchiveType.OffsetRest) 0..100 else 2..100
    if (archive.firstPage !in firstPageRange) {
        errors += "$archivePrefix.first_page must be between ${firstPageRange.first} and 100"
    }
    archive.param?.let { param ->
        if (!archiveParam.matches(param)) {
            errors += "$archivePrefix.param must be a lowercase query parameter name"
        }
    }
    if (archive.type == ArchiveType.FeedPage && archive.param.isNullOrBlank()) {
        errors += "$archivePrefix.param is required for feed-page"
    }
    if (archive.type == ArchiveType.ListingPage &&
        archive.param.isNullOrBlank() &&
        archive.path?.contains(PAGE_TOKEN) != true
    ) {
        errors += "$archivePrefix.path must contain $PAGE_TOKEN or param must be set"
    }
    if (archive.type == ArchiveType.OffsetRest) {
        val path = archive.path.orEmpty()
        if (PAGE_TOKEN !in path || PAGE_SIZE_TOKEN !in path) {
            errors += "$archivePrefix.path must contain $PAGE_TOKEN and $PAGE_SIZE_TOKEN"
        }
    }
    if (archive.type == ArchiveType.WordPressRest) {
        val fields = archive.fields.split(',').map(String::trim).filter(String::isNotEmpty)
        if (fields.isEmpty()) {
            errors += "$archivePrefix.fields must list at least one field"
        }
        fields.forEach { field ->
            if (!archiveField.matches(field)) {
                errors += "$archivePrefix.fields entry is not a REST field name: $field"
            }
        }
    }
}

private fun isHttpsUrl(raw: String): Boolean = runCatching {
    val uri = URI(raw)
    uri.scheme == "https" && !uri.host.isNullOrBlank()
}.getOrDefault(false)

internal fun registrableDomain(raw: String): Pair<String?, Boolean> {
    val url: HttpUrl = raw.toHttpUrlOrNull() ?: return null to true
    val domain = runCatching { url.topPrivateDomain() }
    return if (domain.isFailure) null to false else domain.getOrNull() to true
}
