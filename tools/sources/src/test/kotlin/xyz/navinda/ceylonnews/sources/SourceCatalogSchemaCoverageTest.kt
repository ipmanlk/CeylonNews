package xyz.navinda.ceylonnews.sources

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.SchemaLocation
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.descriptors.SerialDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.ArchiveConfig
import xyz.navinda.ceylonnews.ingest.config.ArchiveTransport
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.ContentConfig
import xyz.navinda.ceylonnews.ingest.config.DateStyle
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.ExtractionConfig
import xyz.navinda.ceylonnews.ingest.config.ItemConfig
import xyz.navinda.ceylonnews.ingest.config.NormalizeConfig
import xyz.navinda.ceylonnews.ingest.config.NormalizeOp
import xyz.navinda.ceylonnews.ingest.config.PrependCondition
import xyz.navinda.ceylonnews.ingest.config.QualityGateConfig
import xyz.navinda.ceylonnews.ingest.config.ReplaceRule
import xyz.navinda.ceylonnews.ingest.config.RobotsConfig
import xyz.navinda.ceylonnews.ingest.config.SourceBundle
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.config.SourceValidator
import xyz.navinda.ceylonnews.ingest.config.TextField
import xyz.navinda.ceylonnews.ingest.config.ThumbnailListingConfig
import xyz.navinda.ceylonnews.ingest.config.TransformationConfig
import xyz.navinda.ceylonnews.ingest.config.UrlRule
import xyz.navinda.ceylonnews.ingest.config.UrlRuleType
import xyz.navinda.ceylonnews.ingest.config.ValidationConfig
import xyz.navinda.ceylonnews.ingest.config.ValidationField
import xyz.navinda.ceylonnews.ingest.config.ValidationRule
import xyz.navinda.ceylonnews.ingest.config.ValidationRuleType

class SourceCatalogSchemaCoverageTest {
    private val schema by lazy {
        val path = requireNotNull(System.getProperty("sourceSchemaPath"))
        ObjectMapper().readTree(File(path))
    }

    @Test
    fun `schema document validates against the Draft 2020-12 meta-schema`() {
        val registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
        val metaSchema = registry.getSchema(
            SchemaLocation.of(SpecificationVersion.DRAFT_2020_12.dialectId)
        )
        val errors = metaSchema.validate(schema)
        assertTrue(errors.joinToString("\\n"), errors.isEmpty())
    }

    @Test
    fun `schema object properties cover every serialized model field`() {
        modelDefinitions().forEach { (definition, descriptor) ->
            assertEquals(
                "properties for $definition",
                descriptor.elementNames(),
                schemaDefinition(definition).path("properties").fieldNames().asSequence().toSet()
            )
        }
    }

    @Test
    fun `schema required fields match model requirements and documented authoring exceptions`() {
        val intentionalRequiredFields = mapOf(
            "sourceShape" to setOf("languages"),
            "sourceLanguage" to setOf("archive"),
            "archiveConfig" to setOf("type"),
            "bundle" to setOf(
                "schema_version",
                "bundle_version",
                "published_at",
                "key_id",
                "sources"
            )
        )

        modelDefinitions().forEach { (definition, descriptor) ->
            val modelRequired = (0 until descriptor.elementsCount)
                .filterNot(descriptor::isElementOptional)
                .map(descriptor::getElementName)
                .toSet()
            val expected = modelRequired + intentionalRequiredFields[definition].orEmpty()
            val actual = schemaDefinition(definition).path("required")
                .map(JsonNode::asText)
                .toSet()
            assertEquals("required fields for $definition", expected, actual)
        }
    }

    @Test
    fun `authoring validation reports only source-document errors`() {
        val schemaFile = File(requireNotNull(System.getProperty("sourceSchemaPath")))
        val sourcesDirectory = schemaFile.parentFile.parentFile
        val sourceFile = sourcesDirectory.resolve("bbc.json")
        val sourceDocument = ObjectMapper().readTree(sourceFile) as ObjectNode
        sourceDocument.put("unknown_field", true)
        val invalidFile = Files.createTempFile("invalid-source", ".json").toFile()
        invalidFile.writeText(ObjectMapper().writeValueAsString(sourceDocument))

        val error = assertThrows(IllegalArgumentException::class.java) {
            SourceCatalogSchema(sourcesDirectory).sourceConfigJson(invalidFile)
        }

        assertTrue(error.message.orEmpty().contains("unknown_field"))
        assertFalse(error.message.orEmpty().contains("schema_version"))
        invalidFile.delete()
    }

    @Test
    fun `schema asserts URL hosts and bundle timestamps`() {
        val schemaFile = File(requireNotNull(System.getProperty("sourceSchemaPath")))
        val sourcesDirectory = schemaFile.parentFile.parentFile
        val mapper = ObjectMapper()
        val sourceDocument = mapper.readTree(sourcesDirectory.resolve("bbc.json")) as ObjectNode
        val discovery = sourceDocument.path("languages").path(0).path("discovery") as ObjectNode
        discovery.put("url", "https://")
        val invalidFile = Files.createTempFile("invalid-source-url", ".json").toFile()
        invalidFile.writeText(mapper.writeValueAsString(sourceDocument))
        val catalogSchema = SourceCatalogSchema(sourcesDirectory)

        assertThrows(IllegalArgumentException::class.java) {
            catalogSchema.sourceConfigJson(invalidFile)
        }
        invalidFile.delete()

        val bundle = mapper.readTree(sourcesDirectory.resolve("bundle.json")) as ObjectNode
        bundle.put("published_at", "2026-13-45T99:99:99Z")
        assertThrows(IllegalArgumentException::class.java) {
            catalogSchema.validateBundle(mapper.writeValueAsBytes(bundle), "invalid bundle")
        }
    }

    @Test
    fun `source authoring schema hint matches the canonical schema id`() {
        val schemaId = schema.path("\$id").asText()
        val sourceSchemaHint = schemaDefinition("sourceDocument")
            .path("properties")
            .path("\$schema")
            .path("const")
            .asText()
        assertEquals(schemaId, sourceSchemaHint)
    }

    @Test
    fun `schema enums match every serialized enum value`() {
        val enumDefinitions = listOf(
            "archiveType" to ArchiveType.serializer().descriptor,
            "archiveTransport" to ArchiveTransport.serializer().descriptor,
            "discoveryType" to DiscoveryType.serializer().descriptor,
            "dateStyle" to DateStyle.serializer().descriptor,
            "urlRuleType" to UrlRuleType.serializer().descriptor,
            "prependCondition" to PrependCondition.serializer().descriptor,
            "validationField" to ValidationField.serializer().descriptor,
            "validationRuleType" to ValidationRuleType.serializer().descriptor,
            "textField" to TextField.serializer().descriptor,
            "normalizeOp" to NormalizeOp.serializer().descriptor
        )

        enumDefinitions.forEach { (definition, descriptor) ->
            val values = schemaDefinition(definition).path("enum")
                .map(JsonNode::asText)
                .toSet()
            assertEquals("enum values for $definition", descriptor.elementNames(), values)
        }
        assertEquals(
            SourceValidator.supportedLanguageCodes,
            schemaDefinition("languageCode").path("enum").map(JsonNode::asText).toSet()
        )
    }

    private fun modelDefinitions() = listOf(
        "sourceShape" to SourceConfig.serializer().descriptor,
        "sourceLanguage" to SourceLanguage.serializer().descriptor,
        "archiveConfig" to ArchiveConfig.serializer().descriptor,
        "discoveryConfig" to DiscoveryConfig.serializer().descriptor,
        "thumbnailListingConfig" to ThumbnailListingConfig.serializer().descriptor,
        "itemConfig" to ItemConfig.serializer().descriptor,
        "urlRule" to UrlRule.serializer().descriptor,
        "extractionConfig" to ExtractionConfig.serializer().descriptor,
        "contentConfig" to ContentConfig.serializer().descriptor,
        "validationConfig" to ValidationConfig.serializer().descriptor,
        "validationRule" to ValidationRule.serializer().descriptor,
        "transformationConfig" to TransformationConfig.serializer().descriptor,
        "replaceRule" to ReplaceRule.serializer().descriptor,
        "normalizeConfig" to NormalizeConfig.serializer().descriptor,
        "robotsConfig" to RobotsConfig.serializer().descriptor,
        "qualityGateConfig" to QualityGateConfig.serializer().descriptor,
        "bundle" to SourceBundle.serializer().descriptor
    )

    private fun schemaDefinition(name: String): JsonNode = schema.path("\$defs").path(name)

    private fun SerialDescriptor.elementNames(): Set<String> =
        (0 until elementsCount).map(::getElementName).toSet()
}
