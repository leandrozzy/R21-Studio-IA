package br.r21.studio.render

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Salva arquivos na galeria via MediaStore (Movies/R21 Studio e Pictures/R21 Studio), com IS_PENDING e nomes únicos. */
object MediaStoreSaver {
    fun saveVideo(ctx: Context, file: File, displayName: String): Uri? = save(ctx, file, displayName, "video/mp4", true)
    fun saveImage(ctx: Context, file: File, displayName: String, mime: String): Uri? = save(ctx, file, displayName, mime, false)

    private fun save(ctx: Context, file: File, name: String, mime: String, video: Boolean): Uri? {
        val resolver = ctx.contentResolver
        val collection = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/R21 Studio")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null // o provedor renomeia em caso de conflito (nunca sobrescreve)
        return try {
            resolver.openOutputStream(uri)?.use { os -> file.inputStream().use { it.copyTo(os) } } ?: throw IllegalStateException("sem stream")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            uri
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) {} // remove arquivo parcial
            null
        }
    }

    @Suppress("unused") private val api = Build.VERSION.SDK_INT
}
