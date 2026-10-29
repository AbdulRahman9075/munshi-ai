package com.munshi_ai.slm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PrefixCacheFilesTest {
    @Test
    fun removesAbandonedFilesButPreservesLiveAndUnrelatedFiles() {
        val directory = Files.createTempDirectory("munshi-cache-test-").toFile()
        val stale = directory.resolve("munshi-prefix-abandoned.state").apply { writeText("old") }
        val unrelated = directory.resolve("other.state").apply { writeText("keep") }
        var first: java.io.File? = null
        var second: java.io.File? = null
        try {
            first = PrefixCacheFiles.acquire(directory)
            assertNotNull(first)
            assertFalse(stale.exists())
            assertTrue(unrelated.exists())

            second = PrefixCacheFiles.acquire(directory)
            assertNotNull(second)
            assertTrue(first!!.exists())
            assertTrue(second!!.exists())
            PrefixCacheFiles.release(first)
            assertFalse(first.exists())
            assertTrue(second.exists())
        } finally {
            PrefixCacheFiles.release(first)
            PrefixCacheFiles.release(second)
            unrelated.delete()
            stale.delete()
            directory.delete()
        }
    }
}
