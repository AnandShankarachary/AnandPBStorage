package com.anand.pbstorage.provider

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Point
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import com.anand.pbstorage.BuildConfig
import com.anand.pbstorage.PbApp
import com.anand.pbstorage.R
import com.anand.pbstorage.core.DriveException
import com.anand.pbstorage.core.JObj
import com.anand.pbstorage.core.Paths
import com.anand.pbstorage.core.long
import com.anand.pbstorage.core.str
import com.anand.pbstorage.drive.Drive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileNotFoundException

/**
 * Shows the drive in Android's Files app and in every app's file picker.
 * Document ids are drive paths ("/Work/report.pdf"); the root is "/".
 */
class PbProvider : DocumentsProvider() {
    companion object {
        private const val TAG = "PbProvider"
        val AUTHORITY = BuildConfig.APPLICATION_ID + ".documents"
        private const val ROOT_ID = "pb"

        private val ROOT_COLS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_MIME_TYPES)
        private val DOC_COLS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        fun notifyAll(ctx: Context) {
            try { ctx.contentResolver.notifyChange(Uri.parse("content://$AUTHORITY/"), null) } catch (_: Exception) {}
        }
        fun notifyRoots(ctx: Context) {
            try { ctx.contentResolver.notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null) } catch (_: Exception) {}
        }
    }

    private val app get() = context!!.applicationContext as PbApp
    private val drive: Drive get() = app.drive
    private val handler: Handler by lazy { Handler(HandlerThread("pb-provider-io").apply { start() }.looper) }

    override fun onCreate(): Boolean = true

    /** Waits (a little) for the drive to connect when another app opens it first. */
    private fun ready() {
        if (drive.status.value.ready) return
        try { runBlocking { withTimeout(25_000) { drive.awaitReady() } } } catch (e: Exception) { throw FileNotFoundException("Anand_PB_Storage is not connected: ${e.message}") }
    }

    private fun node(id: String?): JObj {
        val p = id ?: "/"
        drive.get(p)?.let { return it }
        drive.pending[Paths.keyOf(p)]?.let { pd -> return com.anand.pbstorage.core.jobj("path" to pd.path, "type" to "file", "size" to pd.temp.length(), "mtime" to pd.temp.lastModified(), "pending" to true) }
        throw FileNotFoundException(p)
    }

    // ---------- roots ----------
    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: ROOT_COLS)
        if (app.prefs.mainChatId == 0L) return c // not signed in yet
        val st = drive.status.value
        c.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_ID)
            add(Root.COLUMN_DOCUMENT_ID, "/")
            add(Root.COLUMN_TITLE, "Anand_PB_Storage")
            add(Root.COLUMN_SUMMARY, context!!.getString(R.string.root_summary, com.anand.pbstorage.drive.Format.bytes(st.bytes)))
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_RECENTS)
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(Root.COLUMN_MIME_TYPES, "*/*")
        }
        return c
    }

    // ---------- documents ----------
    private fun addRow(c: MatrixCursor, n: JObj) {
        val p = n.str("path")!!
        val dir = n.str("type") == "dir"
        val name = if (p == "/") "Anand_PB_Storage" else Paths.baseOf(p)
        val mime = if (dir) Document.MIME_TYPE_DIR else Paths.mimeOf(name)
        var flags = 0
        if (dir) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        else flags = flags or Document.FLAG_SUPPORTS_WRITE
        if (p != "/") flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_MOVE or Document.FLAG_SUPPORTS_COPY or Document.FLAG_SUPPORTS_REMOVE
        if (!dir && app.prefs.showThumbnails && (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/") || mime == "application/pdf"))
            flags = flags or Document.FLAG_SUPPORTS_THUMBNAIL
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, p)
            add(Document.COLUMN_DISPLAY_NAME, name)
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_SIZE, if (dir) null else (n.long("size") ?: 0L))
            add(Document.COLUMN_LAST_MODIFIED, n.long("mtime"))
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    override fun queryDocument(documentId: String?, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        if (documentId == "/" || documentId == null) addRow(c, drive.get("/") ?: com.anand.pbstorage.core.jobj("path" to "/", "type" to "dir"))
        else { ready(); addRow(c, node(documentId)) }
        return c
    }

    override fun queryChildDocuments(parentDocumentId: String?, projection: Array<out String>?, sortOrder: String?): Cursor {
        ready()
        val parent = parentDocumentId ?: "/"
        val c = MatrixCursor(projection ?: DOC_COLS)
        for (n in drive.list(parent)) addRow(c, n)
        c.setNotificationUri(context!!.contentResolver, DocumentsContract.buildChildDocumentsUri(AUTHORITY, parent))
        return c
    }

    override fun querySearchDocuments(rootId: String?, query: String?, projection: Array<out String>?): Cursor {
        ready()
        val c = MatrixCursor(projection ?: DOC_COLS)
        if (!query.isNullOrBlank()) for (n in drive.index.search(query)) addRow(c, n)
        return c
    }

    override fun queryRecentDocuments(rootId: String?, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        if (drive.status.value.ready) for (n in drive.index.recent(30)) addRow(c, n)
        return c
    }

    override fun isChildDocument(parentDocumentId: String?, documentId: String?): Boolean {
        val p = Paths.keyOf(parentDocumentId ?: "/"); val d = Paths.keyOf(documentId ?: return false)
        return p == "/" || d.startsWith("$p/")
    }

    override fun getDocumentType(documentId: String?): String {
        val n = drive.get(documentId ?: "/") ?: return Paths.mimeOf(documentId ?: "")
        return if (n.str("type") == "dir") Document.MIME_TYPE_DIR else Paths.mimeOf(n.str("path")!!)
    }

    // ---------- open: stream from Telegram, or write and upload ----------
    override fun openDocument(documentId: String?, mode: String?, signal: CancellationSignal?): ParcelFileDescriptor {
        ready()
        val id = documentId ?: throw FileNotFoundException()
        val m = mode ?: "r"
        if (m.contains('w') || m.contains('a')) return openForWrite(id, m)
        val n = node(id)
        if (n.str("type") == "dir") throw FileNotFoundException("$id is a folder")
        drive.pending[Paths.keyOf(id)]?.let { return ParcelFileDescriptor.open(it.temp, ParcelFileDescriptor.MODE_READ_ONLY) }
        drive.offlineCopy(n)?.let { return ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        val sm = context!!.getSystemService(StorageManager::class.java)
        return sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, StreamCallback(n), handler)
    }

    /** Streams a drive file range by range (1 MB read-ahead), so big videos start playing at once. */
    private inner class StreamCallback(private val n: JObj) : ProxyFileDescriptorCallback() {
        private val size = n.long("size") ?: 0L
        private var bufStart = -1L
        private var buf = ByteArray(0)
        private val CHUNK = 1L shl 20

        override fun onGetSize(): Long = size

        override fun onRead(offset: Long, len: Int, data: ByteArray): Int {
            if (offset >= size) return 0
            val want = minOf(len.toLong(), size - offset).toInt()
            var copied = 0
            try {
                while (copied < want) {
                    val pos = offset + copied
                    if (bufStart < 0 || pos < bufStart || pos >= bufStart + buf.size) {
                        val start = (pos / CHUNK) * CHUNK
                        val count = minOf(CHUNK, size - start).toInt()
                        buf = runBlocking(Dispatchers.IO) { drive.readRange(n, start, count) }
                        bufStart = start
                        if (buf.isEmpty()) break
                    }
                    val inBuf = (pos - bufStart).toInt()
                    val take = minOf(want - copied, buf.size - inBuf)
                    if (take <= 0) break
                    System.arraycopy(buf, inBuf, data, copied, take)
                    copied += take
                }
            } catch (e: Exception) {
                Log.e(TAG, "read ${n.str("path")}", e)
                throw ErrnoException("onRead", OsConstants.EIO)
            }
            return copied
        }

        override fun onRelease() { buf = ByteArray(0) }
    }

    private fun openForWrite(id: String, mode: String): ParcelFileDescriptor {
        val path = Paths.norm(id)
        val key = Paths.keyOf(path)
        val pd = drive.pending[key] ?: Drive.Pending(path, File(context!!.cacheDir, "pending/" + System.nanoTime()).apply { parentFile?.mkdirs(); createNewFile() })
            .also { drive.pending[key] = it }
        // "rw" on an existing file: start from its current content
        val existing = drive.get(path)
        if (!mode.contains('t') && mode != "w" && existing != null && existing.str("type") == "file" && pd.temp.length() == 0L) {
            runBlocking(Dispatchers.IO) { pd.temp.outputStream().use { drive.writeTo(existing, it) {} } }
        }
        var flags = ParcelFileDescriptor.parseMode(mode)
        if (mode == "w") flags = flags or ParcelFileDescriptor.MODE_TRUNCATE
        return ParcelFileDescriptor.open(pd.temp, flags, handler) { err ->
            if (err != null) { drive.pending.remove(key); pd.temp.delete(); notifyAll(context!!); return@open }
            drive.scope.launch {
                try {
                    pd.temp.inputStream().use { ins -> drive.upload(ins, path, pd.temp.length(), System.currentTimeMillis()) }
                } catch (e: Exception) {
                    Log.e(TAG, "upload $path", e)
                } finally {
                    drive.pending.remove(key)
                    pd.temp.delete()
                    notifyAll(context!!)
                }
            }
        }
    }

    // ---------- changes ----------
    private fun <T> exec(block: suspend () -> T): T = try {
        runBlocking(Dispatchers.IO) { block() }
    } catch (e: DriveException) {
        throw IllegalStateException(e.message, e)
    }

    override fun createDocument(parentDocumentId: String?, mimeType: String?, displayName: String?): String {
        ready()
        val parent = parentDocumentId ?: "/"
        val name = Paths.safeName(displayName, "New file")
        val path = drive.freePath(Paths.join(parent, name))
        if (mimeType == Document.MIME_TYPE_DIR) { exec { drive.mkdir(path) }; notifyAll(context!!); return path }
        val f = File(context!!.cacheDir, "pending/" + System.nanoTime()).apply { parentFile?.mkdirs(); createNewFile() }
        drive.pending[Paths.keyOf(path)] = Drive.Pending(path, f)
        notifyAll(context!!)
        return path
    }

    override fun deleteDocument(documentId: String?) {
        ready()
        val id = documentId ?: return
        drive.pending.remove(Paths.keyOf(id))?.temp?.delete()
        if (drive.get(id) != null) exec { drive.delete(id) }
        notifyAll(context!!)
    }

    override fun removeDocument(documentId: String?, parentDocumentId: String?) = deleteDocument(documentId)

    override fun renameDocument(documentId: String?, displayName: String?): String? {
        ready()
        val id = documentId ?: return null
        val to = Paths.join(Paths.parentOf(id), Paths.safeName(displayName, Paths.baseOf(id)))
        exec { drive.move(id, to) }
        notifyAll(context!!)
        return to
    }

    override fun moveDocument(sourceDocumentId: String?, sourceParentDocumentId: String?, targetParentDocumentId: String?): String {
        ready()
        val src = sourceDocumentId ?: throw FileNotFoundException()
        val to = drive.freePath(Paths.join(targetParentDocumentId ?: "/", Paths.baseOf(src)))
        exec { drive.move(src, to) }
        notifyAll(context!!)
        return to
    }

    override fun copyDocument(sourceDocumentId: String?, targetParentDocumentId: String?): String {
        ready()
        val src = sourceDocumentId ?: throw FileNotFoundException()
        val to = drive.freePath(Paths.join(targetParentDocumentId ?: "/", Paths.baseOf(src)))
        exec { drive.copy(src, to) }
        notifyAll(context!!)
        return to
    }

    // ---------- thumbnails (preview cache) ----------
    override fun openDocumentThumbnail(documentId: String?, sizeHint: Point?, signal: CancellationSignal?): AssetFileDescriptor {
        ready()
        val n = node(documentId)
        val f = runBlocking(Dispatchers.IO) { drive.thumbnail(n) } ?: throw FileNotFoundException("No preview")
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0, f.length())
    }
}
