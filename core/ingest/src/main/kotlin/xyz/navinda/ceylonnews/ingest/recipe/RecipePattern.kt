package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.Serializable

/**
 * A pattern as it is written in a recipe, before compilation.
 *
 * The build and the engine compile it with re2j. Flags belong inside the pattern,
 * such as `(?i)`. A pattern is limited to 500 characters.
 */
@Serializable
@JvmInline
value class RecipePattern(val source: String) {
    override fun toString(): String = source
}
