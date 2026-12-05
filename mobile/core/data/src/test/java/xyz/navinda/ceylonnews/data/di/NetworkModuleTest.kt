package xyz.navinda.ceylonnews.data.di

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.Cache
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NetworkModuleTest {
    @Test
    fun `ingest http cache is capped below its hard storage limit`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache: Cache = NetworkModule.provideIngestCache(context)

        assertEquals(30L * MIB, cache.maxSize())

        cache.close()
        cache.delete()
    }

    private companion object {
        const val MIB = 1024L * 1024L
    }
}
