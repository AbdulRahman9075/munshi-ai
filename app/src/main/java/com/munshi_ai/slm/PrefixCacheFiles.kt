package com.munshi_ai.slm

import java.io.File
import java.io.IOException

/** Owns temporary snapshots and removes snapshots left by an earlier process. */
internal object PrefixCacheFiles {
    private const val PREFIX = "munshi-prefix-"
    private const val SUFFIX = ".state"
    private val lock = Any()
    private val livePaths = mutableSetOf<String>()

    fun acquire(directory: File): File? = synchronized(lock) {
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX) && file.absolutePath !in livePaths) {
                file.delete()
            }
        }
        try {
            File.createTempFile(PREFIX, SUFFIX, directory).also { livePaths.add(it.absolutePath) }
        } catch (_: IOException) {
            null
        }
    }

    fun release(file: File?) {
        if (file == null) return
        synchronized(lock) {
            if (livePaths.remove(file.absolutePath)) file.delete()
        }
    }
}
