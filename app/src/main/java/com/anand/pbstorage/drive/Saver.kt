package com.anand.pbstorage.drive

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.anand.pbstorage.Prefs
import java.io.File
import java.io.OutputStream

/**
 * Writes a downloaded file to the phone:
 *  - into a folder the user picked ("Change"), or
 *  - Download/Anand_PB_Storage/<relative path> by default.
 * Folder structure is kept through the relative path ("Work/Reports/a.pdf").
 */
object Saver {
    const val DEFAULT_DIR = "Anand_PB_Storage"

    fun describe(prefs: Prefs, sub: String = ""): String {
        val tree = prefs.downloadTreeUri
        val base = if (tree.isNotEmpty()) Uri.decode(Uri.parse(tree).lastPathSegment ?: tree).substringAfter(':').ifEmpty { "/" }.let { "…/$it" }
        else "Download / $DEFAULT_DIR"
        return if (sub.isEmpty()) base else "$base / $sub"
    }

    suspend fun save(ctx: Context, prefs: Prefs, relPath: String, mime: String, write: suspend (OutputStream) -> Unit) {
        val rel = relPath.trim('/')
        val dir = rel.substringBeforeLast('/', "")
        val name = rel.substringAfterLast('/')
        val tree = prefs.downloadTreeUri
        when {
            tree.isNotEmpty() -> saveToTree(ctx, Uri.parse(tree), dir, name, mime, write)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> saveToDownloads(ctx, dir, name, mime, write)
            else -> {
                @Suppress("DEPRECATION")
                val base = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DEFAULT_DIR)
                val target = uniqueFile(File(base, dir).apply { mkdirs() }, name)
                val tmp = File(target.path + ".part")
                tmp.outputStream().buffered(1 shl 20).use { write(it) }
                tmp.renameTo(target)
            }
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while (f.exists()) { f = File(dir, "$stem ($i)$ext"); i++ }
        return f
    }

    private suspend fun saveToDownloads(ctx: Context, dir: String, name: String, mime: String, write: suspend (OutputStream) -> Unit) {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DEFAULT_DIR + (if (dir.isEmpty()) "" else "/$dir"))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException("Cannot create file in Downloads")
        try {
            resolver.openOutputStream(uri)!!.buffered(1 shl 20).use { write(it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null); throw e
        }
    }

    private suspend fun saveToTree(ctx: Context, tree: Uri, dir: String, name: String, mime: String, write: suspend (OutputStream) -> Unit) {
        val resolver = ctx.contentResolver
        var parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        for (seg in dir.split('/').filter { it.isNotEmpty() }) {
            val found = findChild(ctx, tree, parent, seg)
            parent = found ?: (DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, seg)
                ?: throw IllegalStateException("Cannot create folder $seg"))
        }
        val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw IllegalStateException("Cannot create $name")
        try { resolver.openOutputStream(doc)!!.buffered(1 shl 20).use { write(it) } } catch (e: Exception) { DocumentsContract.deleteDocument(resolver, doc); throw e }
    }

    private fun findChild(ctx: Context, tree: Uri, parent: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        ctx.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return null
    }
}
