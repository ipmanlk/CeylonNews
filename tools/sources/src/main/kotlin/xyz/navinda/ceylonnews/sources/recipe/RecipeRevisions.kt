package xyz.navinda.ceylonnews.sources.recipe

/** Builds the current recipe and one revision for each `older` layer, newest first. */
internal object RecipeRevisions {
    fun build(description: PipelineBuild): List<FinishedRecipe> {
        val variables = description.variables.toMutableMap()
        var current = finish(description.merged, variables, description)
        val revisions = mutableListOf(record(description, current))
        description.older.forEachIndexed { index, layer ->
            addVariables(layer, variables)
            val overlay = SourcedObject(layer.fields - "vars", layer.origin)
            val merged = RecipeMerge.merge(current, overlay, "", layer.origin) as? SourcedObject
                ?: throw MergeException(
                    layer.origin,
                    "older[$index]",
                    "an older entry must leave a recipe object"
                )
            current = finish(merged, variables, description)
            revisions += record(description, current)
        }
        return revisions
    }

    private fun finish(
        merged: SourcedObject,
        variables: Map<String, String>,
        description: PipelineBuild
    ): SourcedObject {
        val listNames = listVariableNames(merged)
        val filled = fillVariables(merged, variables - listNames) as? SourcedObject
            ?: throw AuthoringException("${description.origin}: recipe is not an object")
        checkVariables(filled, listNames, "")
        checkListIds(filled)
        return RecipeFinish.finish(filled, description.origin)
    }

    private fun record(description: PipelineBuild, recipe: SourcedObject): FinishedRecipe =
        FinishedRecipe(
            description.pipeline,
            recipe.toJson(),
            originsOf(recipe),
            description.sourceName,
            description.homepage,
            description.state,
            description.reason,
            description.origin
        )
}
