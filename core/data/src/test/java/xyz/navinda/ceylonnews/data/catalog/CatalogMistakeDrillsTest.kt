package xyz.navinda.ceylonnews.data.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.feed.FeedTestBase
import xyz.navinda.ceylonnews.data.feed.TEST_PIPELINE
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision

/**
 * Mistakes in our own bundles, run through the real store with throwaway keys. A spare key
 * installs like the current one, an unknown key is refused, and a higher version carrying
 * older content puts the older recipe back. The other rows of section 4.5 that need a
 * bundle with a broken pipeline or an undone recipe are proved by CatalogStoreTest and
 * RecipeActivationStoreTest.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class CatalogMistakeDrillsTest : FeedTestBase() {
    private val storeDirectory = File("build/tmp/catalog-mistakes")

    @Before
    fun clearStoreDirectory() {
        storeDirectory.deleteRecursively()
    }

    @After
    fun removeStoreDirectory() {
        storeDirectory.deleteRecursively()
    }

    @Test
    fun `a bundle signed with the spare key installs and one from an unpinned key is refused`() =
        runTest {
            val spare = ThrowawayKey("spare-test-key")
            val rogue = ThrowawayKey("rogue-test-key")
            val reader = BundleReader(
                mapOf(
                    CatalogSigning.KEY_ID to CatalogSigning.publicKey,
                    spare.id to spare.publicKey
                )
            )
            val store = store(reader = reader)
            store.load()

            val fromSpare = store.install(
                spare.signed(bundle(2, card = "card-2").copy(keyId = spare.id))
            )
            assertEquals(CatalogInstall.Activated(2), fromSpare)

            val fromRogue = store.install(
                rogue.signed(bundle(3, card = "card-3").copy(keyId = rogue.id))
            )
            assertTrue(fromRogue is CatalogInstall.Refused)
            assertTrue(
                (fromRogue as CatalogInstall.Refused).reason is CatalogInstallFailure.InvalidBundle
            )
            assertEquals(2, checkNotNull(store.state.value).version)
        }

    @Test
    fun `older content under a higher version puts the older recipe back`() = runTest {
        val changes = RecordingChanges()
        val store = store(changes = changes)
        store.load()
        val upgrade = store.install(CatalogSigning.signed(bundle(2, card = "card-2")))
        assertEquals(CatalogInstall.Activated(2), upgrade)
        assertEquals("card-2", changes.applied.last().current.hashes.card)

        val rollback = store.install(CatalogSigning.signed(bundle(3, card = "card-1")))

        assertEquals(CatalogInstall.Activated(3), rollback)
        assertEquals(2, changes.applied.size)
        assertEquals("card-1", changes.applied.last().current.hashes.card)
        val state = checkNotNull(store.state.value)
        assertEquals(3, state.version)
        assertEquals("card-1", checkNotNull(state.pipeline(TEST_PIPELINE)).revision?.hashes?.card)
    }

    @Test
    fun `a pipeline whose newest recipe needs a newer engine uses its older revision`() = runTest {
        val store = store()
        store.load()
        val older =
            RecipeRevision(EngineLevel.CURRENT, catalogHashes(card = "card-2"), catalogRecipe())
        val newest = RecipeRevision(
            EngineLevel.CURRENT + 1,
            catalogHashes(card = "card-3"),
            catalogRecipe()
        )
        val pipeline = catalogPipeline(TEST_PIPELINE).copy(recipes = listOf(newest, older))

        val installed = store.install(
            CatalogSigning.signed(catalogBundle(2, listOf(pipeline)))
        )

        assertEquals(CatalogInstall.Activated(2), installed)
        val ada = checkNotNull(checkNotNull(store.state.value).pipeline(TEST_PIPELINE))
        assertEquals(CatalogStatus.ACTIVE, ada.status)
        assertEquals("card-2", ada.revision?.hashes?.card)
    }

    private fun bundle(version: Int, card: String): Bundle = catalogBundle(
        version,
        listOf(catalogPipeline(TEST_PIPELINE, hashes = catalogHashes(card = card)))
    )

    private fun store(
        reader: BundleReader = CatalogSigning.reader(),
        changes: RecipeChangeApplier = RecipeActivation(database, clock)
    ): CatalogStore = CatalogStore(
        database = database,
        directory = storeDirectory,
        packaged = PackagedBundle { CatalogSigning.signed(bundle(1, card = "card-1")) },
        reader = reader,
        selection = SourceSelectionMover.None,
        recipeChanges = changes,
        clock = clock,
        dispatcher = Dispatchers.IO
    )
}

/** A signing key made for one test. Only the public half is ever pinned. */
internal class ThrowawayKey(val id: String) {
    private val provider = BouncyCastleProvider()
    private val pair = KeyPairGenerator.getInstance("MLDSA", provider)
        .apply { initialize(MLDSAParameterSpec.ml_dsa_65) }
        .generateKeyPair()

    val publicKey: String = Base64.getEncoder().encodeToString(pair.public.encoded)

    fun signed(bundle: Bundle): SignedBundle {
        val bytes = catalogBundleBytes(bundle)
        val signer = Signature.getInstance(CatalogSigning.ALGORITHM, provider)
        signer.initSign(pair.private)
        signer.update(bytes)
        val encoded = Base64.getEncoder().encodeToString(signer.sign())
        val envelope = "${CatalogSigning.ALGORITHM}\n$id\n$encoded\n"
        return SignedBundle(bytes, envelope.toByteArray(Charsets.US_ASCII))
    }
}
