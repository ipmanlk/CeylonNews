package xyz.navinda.ceylonnews.sources

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.Schema
import com.networknt.schema.SchemaLocation
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import java.io.File

/** Validates authoring documents and generated bundles against the published catalog schema. */
internal class SourceCatalogSchema(sourcesDirectory: File) {
    private val mapper = ObjectMapper()
    private val schemaFile = File(sourcesDirectory, SCHEMA_RELATIVE_PATH)
    private val schema: Schema
    private val schemaId: String

    init {
        require(schemaFile.isFile) { "Source catalog schema not found: $schemaFile" }
        val schemaDocument = mapper.readTree(schemaFile) as? ObjectNode
            ?: throw IllegalArgumentException(
                "Source catalog schema must be a JSON object: $schemaFile"
            )
        schemaId = schemaDocument.path("\$id").asText()
        require(schemaId.isNotBlank()) { "Source catalog schema must declare an \$id: $schemaFile" }
        val registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
        val metaSchema = registry.getSchema(
            SchemaLocation.of(SpecificationVersion.DRAFT_2020_12.dialectId)
        )
        val schemaErrors = metaSchema.validate(schemaDocument)
        require(schemaErrors.isEmpty()) {
            "$schemaFile is not a valid Draft 2020-12 schema:\n${schemaErrors.joinToString("\n")}"
        }
        schema = registry.getSchema(schemaDocument)
    }

    fun sourceConfigJson(file: File): String {
        val document = readJson(file.readBytes(), file.path)
        requireValid(document, file.path)
        val sourceConfig = document as? ObjectNode
            ?: throw IllegalArgumentException("${file.path}: expected a JSON object")
        return mapper.writeValueAsString(
            sourceConfig.deepCopy().apply {
                remove("\$schema")
            }
        )
    }

    fun validateBundle(payload: ByteArray, label: String) {
        requireValid(readJson(payload, label), label)
    }

    private fun readJson(payload: ByteArray, label: String): JsonNode = try {
        mapper.readTree(payload) ?: throw IllegalArgumentException("empty JSON document")
    } catch (error: Exception) {
        throw IllegalArgumentException("$label is not valid JSON: ${error.message}", error)
    }

    private fun requireValid(document: JsonNode, label: String) {
        val errors = schema.validate(document) { executionContext ->
            executionContext.executionConfig { config ->
                config.formatAssertionsEnabled(true)
            }
        }
        require(errors.isEmpty()) {
            buildString {
                append(label)
                append(" does not match ")
                append(schemaId)
                errors.sortedBy { it.toString() }.forEach { error ->
                    append("\n")
                    append(error)
                }
            }
        }
    }

    private companion object {
        const val SCHEMA_RELATIVE_PATH = "schema/source-catalog-v1.schema.json"
    }
}
