package xyz.navinda.ceylonnews.sources

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.Schema
import com.networknt.schema.SchemaLocation
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import java.io.File
import kotlinx.serialization.json.JsonElement

/** The four authoring schemas, loaded once and checked against the Draft 2020-12 meta-schema. */
internal class RecipeSchemas(private val sourcesDirectory: File) {
    data class Issue(val path: String, val message: String)

    private val mapper = ObjectMapper()
    private val registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)

    val recipe: Schema = load("recipe.schema.json")
    val publisher: Schema = load("publisher.schema.json")
    val words: Schema = load("words.schema.json")
    val bundle: Schema = load("bundle.schema.json")

    fun issues(schema: Schema, document: JsonElement): List<Issue> =
        issues(schema, mapper.readTree(document.toString()))

    fun issues(schema: Schema, document: JsonNode): List<Issue> {
        val errors = schema.validate(document) { context ->
            context.executionConfig { config -> config.formatAssertionsEnabled(true) }
        }
        return errors.map { error ->
            var path = pointer(error.instanceLocation.toString())
            val property = error.property
            if (property != null && !path.endsWith(property)) {
                path = if (path.isEmpty()) property else "$path.$property"
            }
            Issue(path, error.message)
        }
    }

    private fun load(name: String): Schema {
        val file = File(sourcesDirectory, "schema/$name")
        require(file.isFile) { "Schema not found: $file" }
        val document = mapper.readTree(file) as? ObjectNode
            ?: throw IllegalArgumentException("Schema must be a JSON object: $file")
        val meta = registry.getSchema(
            SchemaLocation.of(SpecificationVersion.DRAFT_2020_12.dialectId)
        )
        val metaErrors = meta.validate(document)
        require(metaErrors.isEmpty()) {
            "$file is not a valid Draft 2020-12 schema:\n${metaErrors.joinToString("\n")}"
        }
        return registry.getSchema(SchemaLocation.of(file.toURI().toString()), document)
    }

    private fun pointer(location: String): String {
        if (location.isEmpty() || location == "/") return ""
        val steps = location.removePrefix("/").split('/').map { step ->
            step.replace("~1", "/").replace("~0", "~")
        }
        val path = StringBuilder()
        steps.forEach { step ->
            if (step.toIntOrNull() != null) {
                path.append('[').append(step).append(']')
            } else {
                if (path.isNotEmpty()) path.append('.')
                path.append(step)
            }
        }
        return path.toString()
    }
}
