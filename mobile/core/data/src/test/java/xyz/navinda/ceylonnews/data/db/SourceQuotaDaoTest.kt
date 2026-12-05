package xyz.navinda.ceylonnews.data.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The archive allowance is per publisher per day and shared by all callers. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceQuotaDaoTest {
    private lateinit var database: CnDatabase
    private lateinit var dao: SourceQuotaDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        dao = database.sourceQuotaDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `the daily allowance stops at the limit and resets on the next day`() = runTest {
        assertTrue(dao.tryReserve("source", day = 1, limit = 2))
        assertTrue(dao.tryReserve("source", day = 1, limit = 2))
        assertFalse(dao.tryReserve("source", day = 1, limit = 2))

        assertTrue(dao.tryReserve("source", day = 2, limit = 2))
        assertTrue(dao.tryReserve("source", day = 2, limit = 2))
        assertFalse(dao.tryReserve("source", day = 2, limit = 2))
    }

    @Test
    fun `removing a publisher clears only its row`() = runTest {
        dao.tryReserve("kept", day = 1, limit = 5)
        dao.tryReserve("removed", day = 1, limit = 5)

        dao.deleteMissing(listOf("kept"))

        assertNotNull(dao.get("kept"))
        assertNull(dao.get("removed"))
    }
}
