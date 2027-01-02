package com.llpop.koil.data.settings

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class KoilDataStoresTest {

    private val baseContext = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(baseContext.cacheDir, "koil-datastores-test").apply {
        deleteRecursively()
        mkdirs()
    }

    @After
    fun tearDown() {
        KoilDataStores.clearForTest()
        root.deleteRecursively()
    }

    @Test
    fun `stores are keyed by path and pruned when their directory disappears`() {
        val firstDir = File(root, "first").apply { mkdirs() }
        val firstContext = FixedFilesDirContext(baseContext, firstDir)
        val first = KoilDataStores.preferences(firstContext, "test_store")
        assertSame(first, KoilDataStores.preferences(firstContext, "test_store"))

        firstDir.deleteRecursively()
        // Reuse the same context/path: caching only by path would return the stale instance whose directory is gone.
        val second = KoilDataStores.preferences(firstContext, "test_store")
        assertNotSame(first, second)
        assertSame(second, KoilDataStores.preferences(firstContext, "test_store"))
    }

    private class FixedFilesDirContext(base: Context, private val dir: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = dir
    }
}
