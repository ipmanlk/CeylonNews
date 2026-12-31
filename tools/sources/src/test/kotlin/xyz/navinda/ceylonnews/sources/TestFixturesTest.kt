package xyz.navinda.ceylonnews.sources

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The checked-in app fixtures are exactly what the build tool generates. */
class TestFixturesTest {
    @Test
    fun `generated fixtures match the checked-in test resources byte for byte`() {
        val sources = File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
        val expected = File(requireNotNull(System.getProperty("testResourcesDirectory")))
        val actual = Files.createTempDirectory("test-fixtures").toFile()
        try {
            TestFixtures.write(sources, actual)
            val expectedFiles = files(expected)
            assertEquals(expectedFiles, files(actual))
            assertTrue(expectedFiles.isNotEmpty())
            for (relative in expectedFiles) {
                val expectedFile = expected.resolve(relative)
                val actualFile = actual.resolve(relative)
                assertTrue(relative, actualFile.isFile)
                assertArrayEquals(
                    relative,
                    expectedFile.readBytes(),
                    actualFile.readBytes()
                )
            }
        } finally {
            actual.deleteRecursively()
        }
    }

    private fun files(root: File): List<String> = root.walkTopDown()
        .filter(File::isFile)
        .map { it.toRelativeString(root).replace(File.separatorChar, '/') }
        .sorted()
        .toList()
}
