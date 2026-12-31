package xyz.navinda.ceylonnews.ui.source

import kotlinx.coroutines.flow.first
import xyz.navinda.ceylonnews.data.model.Language

/** The requested language first, then the stored one, within the publisher's list. */
internal fun sourceLanguageFor(
    stored: Language,
    requested: Language?,
    supportedCodes: List<String>
): Language = supportedSourceLanguage(
    stored = requested?.takeIf { it != Language.Unknown } ?: stored,
    supportedCodes = supportedCodes
)

/** The stored language when the publisher supports it, else its first language. */
internal fun supportedSourceLanguage(stored: Language, supportedCodes: List<String>): Language {
    val supported = supportedCodes.mapNotNull { code ->
        Language.fromCode(code).takeIf { it != Language.Unknown }
    }
    return when {
        supported.isEmpty() -> stored
        stored in supported -> stored
        else -> supported.first()
    }
}
