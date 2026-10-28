package com.munshi_ai.slm

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Finds and manages the files the SLM layer needs: the GGUF model, the grammar, the system prompt,
 * the dataset examples. Search order for every file: internal storage, app-specific external storage, assets.
 *
 * During development the easiest way to deliver the model is adb:
 *   adb push model.gguf /sdcard/Android/data/<applicationId>/files/slm/munshiai.gguf
 * (run the app once first so the folder exists).
 */
class ModelStore(context: Context) {

    private val appContext = context.applicationContext

    /** filesDir/slm */
    val internalDir: File = File(appContext.filesDir, DIR).apply { mkdirs() }

    /** Android/data/<applicationId>/files/slm (null if external storage is unavailable). */
    val externalDir: File? = appContext.getExternalFilesDir(DIR)?.apply { mkdirs() }

    /** A real file on disk (internal first, then external), or null. */
    fun findFile(name: String): File? {
        val internal = File(internalDir, name)
        if (internal.isFile) return internal
        val external = externalDir?.let { File(it, name) }
        if (external != null && external.isFile) return external
        return null
    }

    /** Text of a small file (grammar, prompt, dataset): disk first, then assets. Null if not found anywhere. */
    fun readText(name: String): String? {
        findFile(name)?.let { return it.readText(Charsets.UTF_8) }
        return try {
            appContext.assets.open("$DIR/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: IOException) {
            null
        }
    }

    /** Read a bundled asset without allowing an app-storage file to override it. */
    fun readAssetText(name: String): String? = try {
        appContext.assets.open("$DIR/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (e: IOException) {
        null
    }

    /**
     * Returns the model as a real file. If it is only bundled in assets it is copied to internal storage first
     * (llama.cpp needs a file path). [onProgress] receives the bytes copied so far.
     * Returns null if the model is nowhere to be found.
     */
    @Throws(IOException::class)
    fun prepareModel(name: String, onProgress: ((Long) -> Unit)? = null): File? {
        findFile(name)?.let { return it }
        val assetPath = "$DIR/$name"
        val bundled = try {
            appContext.assets.open(assetPath).close()
            true
        } catch (e: IOException) {
            false
        }
        if (!bundled) return null
        appContext.assets.open(assetPath).use { return copyTo(it, File(internalDir, name), onProgress) }
    }

    /** Copies a file the user picked (e.g. with the system file picker) into internal storage. */
    @Throws(IOException::class)
    fun importFromUri(uri: Uri, name: String, onProgress: ((Long) -> Unit)? = null): File {
        val input = appContext.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
        return input.use { copyTo(it, File(internalDir, name), onProgress) }
    }

    /** Deletes the copy in internal storage. Returns true if something was removed. */
    fun deleteInternal(name: String): Boolean = File(internalDir, name).delete()

    /** Human-readable list of the folders searched, for error messages. */
    fun describeLocations(): String =
        listOfNotNull(internalDir.absolutePath, externalDir?.absolutePath, "assets/$DIR").joinToString(" or ")

    private fun copyTo(input: InputStream, target: File, onProgress: ((Long) -> Unit)?): File {
        val temp = File(target.parentFile, target.name + ".part")
        temp.outputStream().use { out ->
            val buffer = ByteArray(1 shl 20)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                total += n
                onProgress?.invoke(total)
            }
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) throw IOException("Could not move ${temp.name} into place")
        return target
    }

    companion object {
        const val DIR = "slm"
    }
}
