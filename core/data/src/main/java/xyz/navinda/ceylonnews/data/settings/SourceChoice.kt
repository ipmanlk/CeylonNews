package xyz.navinda.ceylonnews.data.settings

/** How the reader chose the sources of one language. */
sealed interface SourceChoice {
    /** The app's short list of popular publishers for the language. */
    data object Recommended : SourceChoice

    /** Every publisher in the language. */
    data object All : SourceChoice

    /** Only the named publishers; never empty. */
    data class Only(val ids: Set<String>) : SourceChoice {
        init {
            require(ids.isNotEmpty()) { "source choice needs at least one source" }
        }
    }
}
