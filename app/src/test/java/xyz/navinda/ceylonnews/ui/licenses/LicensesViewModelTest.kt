package xyz.navinda.ceylonnews.ui.licenses

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicensesViewModelTest {
    @Test
    fun `the RE2J licence is bundled with its BSD title`() {
        assertEquals("RE2/J (BSD)", LicensesViewModel.licenseTitle("re2j_bsd.txt"))

        val asset = assetRoot().resolve("licenses/re2j_bsd.txt")
        assertTrue(asset.isFile)
        assertTrue(asset.readText().contains("Redistribution and use in source and binary forms"))
    }

    private fun assetRoot(): File = listOf(
        File("src/main/assets"),
        File("app/src/main/assets")
    ).first { it.isDirectory }
}
