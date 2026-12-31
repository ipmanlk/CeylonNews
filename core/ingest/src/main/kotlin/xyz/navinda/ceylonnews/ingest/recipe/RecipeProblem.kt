package xyz.navinda.ceylonnews.ingest.recipe

/** One problem in one recipe: the pipeline, the field path and a plain message. */
data class RecipeProblem(val pipeline: String, val path: String, val message: String) {
    override fun toString(): String =
        if (path.isEmpty()) "$pipeline: $message" else "$pipeline $path: $message"
}

/** What the recipe rules need to know from outside the recipe itself. */
data class RecipeContext(val phraseLists: Set<String> = RecipeDefaults.PHRASE_LISTS) {
    fun hasPhraseList(name: String): Boolean = name in phraseLists
}
