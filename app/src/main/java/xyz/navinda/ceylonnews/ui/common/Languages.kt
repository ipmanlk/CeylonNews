package xyz.navinda.ceylonnews.ui.common

import xyz.navinda.ceylonnews.data.model.Language

/** The three endonyms and the trilingual heading, kept as text because they are not translated. */
object Languages {
    fun endonym(language: Language): String = when (language) {
        Language.Si -> "සිංහල"
        Language.Ta -> "தமிழ்"
        else -> "English"
    }

    fun badge(language: Language): String = when (language) {
        Language.Si -> "SI"
        Language.Ta -> "TA"
        else -> "EN"
    }

    /** The three choices the screen offers, always in this order. */
    val choices = listOf(Language.En, Language.Si, Language.Ta)
}
