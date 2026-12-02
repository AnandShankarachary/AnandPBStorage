package com.anand.pbstorage.drive

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import com.anand.pbstorage.Prefs
import com.anand.pbstorage.core.DriveException
import com.anand.pbstorage.core.IndexStore
import com.anand.pbstorage.core.JObj
import com.anand.pbstorage.core.Json
import com.anand.pbstorage.core.Merge
import com.anand.pbstorage.core.Paths
import com.anand.pbstorage.core.asObj
import com.anand.pbstorage.core.deepCopy
import com.anand.pbstorage.core.jobj
import com.anand.pbstorage.core.list
import com.anand.pbstorage.core.long
import com.anand.pbstorage.core.obj
import com.anand.pbstorage.core.str
import com.anand.pbstorage.core.bool
import com.anand.pbstorage.provider.PbProvider
import com.anand.pbstorage.tg.Tg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

data class DriveStatus(
    val ready: Boolean = false,
    val connecting: Boolean = false,
    val channelTitle: String = "",
    val files: Int = 0,
    val folders: Int = 0,
    val bytes: Long = 0,
    val lastIndexSave: Long = 0,
    val syncing: Boolean = false,
    val syncProgress: String = "",
    val error: String? = null,
)

/**
 * The drive: index + Telegram. Same rules as the PC app (engine.js / webdav.js / pastas.js / sync.js),
 * so the PC and the phone share one drive.
 */
class Drive(private val ctx: Context, val prefs: Prefs, val tg: Tg) {
    companion object {
        private const val TAG = "Drive"
        /** Below Telegram's 2 GB per-file limit (same as the PC). */
        const val PART_SIZE = 1900L * 1024 * 1024
        const val PREVIEW_MAX = 1024L * 1024 * 1024
    }

    val index = IndexStore(File(ctx.filesDir, "indice.json"))
    private val baseFile = File(ctx.filesDir, "indice-base.json")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serial = Mutex()
    private val syncLock = Mutex()
    val transfers = Transfers(ctx)

    private val _status = MutableStateFlow(DriveStatus())
    val status: StateFlow<DriveStatus> = _status
    /** Goes up on every index change; screens and the Files app refresh from it. */
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version

    private var startJob: Job? = null
    private var backupJob: Job? = null
    private var loopJob: Job? = null

    /** Files being written by other apps through the Files app, before their upload finishes. */
    data class Pending(val path: String, val temp: File)
    val pending = ConcurrentHashMap<String, Pending>()

    private val msgCache = ConcurrentHashMap<String, Pair<Long, JObj>>()

    init {
        index.load()
        index.onChange = { onIndexChanged() }
        refreshStats()
    }

    private fun refreshStats() {
        val s = index.stats()
        _status.value = _status.value.copy(files = s.files, folders = s.dirs, bytes = s.bytes, lastIndexSave = prefs.lastIndexSaveAt,
            channelTitle = prefs.mainChannelTitle)
    }

    private fun onIndexChanged() {
        _version.value = _version.value + 1
        refreshStats()
        PbProvider.notifyAll(ctx)
        scheduleBackup()
    }

    // ---------- start / remote index ----------
    /** Connects the drive once Telegram is signed in. Safe to call many times. */
    fun start(): Job {
        startJob?.let { if (it.isActive || _status.value.ready) return it }
        val j = scope.launch {
            try {
                _status.value = _status.value.copy(connecting = true, error = null)
                tg.awaitReady()
                tg.me()
                val (_, title) = tg.ensureMainChannel()
                _status.value = _status.value.copy(channelTitle = title)
                loadIndex()
                _status.value = _status.value.copy(ready = true, connecting = false)
                PbProvider.notifyRoots(ctx)
                startLoop()
            } catch (e: Exception) {
                Log.e(TAG, "start", e)
                _status.value = _status.value.copy(connecting = false, error = e.message)
            }
        }
        startJob = j
        return j
    }

    suspend fun awaitReady() { if (!_status.value.ready) start().join(); if (!_status.value.ready) throw DriveException("EOFFLINE", _status.value.error ?: "Not connected") }

    private fun startLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (true) {
                delay(60_000)
                try { refreshRemote() } catch (e: Exception) { Log.w(TAG, "refresh", e) }
            }
        }
    }

    private fun readBase(): JObj? = try { Json.obj(baseFile.readText()) } catch (_: Exception) { null }
    private fun writeBase(j: JObj) { try { baseFile.writeText(Json.stringify(j)) } catch (_: Exception) {} }

    private suspend fun downloadIndex(msg: JObj): JObj {
        val f = tg.fileOfMessage(msg) ?: throw DriveException("ENOENT", "Index file missing")
        val path = tg.downloadWhole(f.id, 32)
        val text = File(path).readText(Charsets.UTF_8)
        tg.deleteLocal(f.id)
        return Json.obj(text)
    }

    private suspend fun loadIndex() {
        val hasLocal = index.load() && index.stats().let { it.files + it.dirs > 0 }
        val latest = tg.findLatestIndex(prefs.mainChatId) ?: run { if (!hasLocal) index.saveNow(); return }
        val (id, msg) = latest
        if (id == prefs.lastBackupMsgId && hasLocal) return
        val remote = downloadIndex(msg)
        if (!hasLocal) {
            index.fromJSON(remote); index.saveNow(); writeBase(remote)
            prefs.lastBackupMsgId = id
            onIndexChangedQuiet()
        } else applyRemote(remote, id)
    }

    private fun onIndexChangedQuiet() { _version.value = _version.value + 1; refreshStats(); PbProvider.notifyAll(ctx) }

    /** Merges the index another device saved with ours (3-way, like the PC). */
    private fun applyRemote(remote: JObj, id: Long) {
        val r = Merge.mergeIndexes(readBase(), index.toJSON(), remote)
        index.fromJSON(r.json)
        index.saveNow()
        writeBase(remote)
        prefs.lastBackupMsgId = id
        if (!r.sameAsRemote) index.changed() else onIndexChangedQuiet()
    }

    /** Looks for a newer index saved by the PC (or another phone). Returns true if something changed. */
    suspend fun refreshRemote(): Boolean = serial.withLock {
        val latest = tg.findLatestIndex(prefs.mainChatId) ?: return@withLock false
        if (latest.first == prefs.lastBackupMsgId) return@withLock false
        applyRemote(downloadIndex(latest.second), latest.first)
        true
    }

    @Volatile private var backupDue = 0L

    /** Saves the index ~20 s after the last change (one worker; never cancels a save in progress). */
    private fun scheduleBackup() {
        backupDue = System.currentTimeMillis() + 20_000
        if (backupJob?.isActive == true) return
        backupJob = scope.launch {
            while (true) {
                val wait = backupDue - System.currentTimeMillis()
                if (wait > 0) { delay(wait); continue }
                val due = backupDue
                try { backupNow() } catch (e: Exception) {
                    Log.w(TAG, "backup", e)
                    backupDue = System.currentTimeMillis() + 60_000
                    continue
                }
                if (backupDue == due) break // nothing changed while saving
            }
        }
    }

    /** Saves the index to the storage channel (pinned), like the PC does. */
    suspend fun backupNow() = serial.withLock {
        if (!_status.value.ready) return@withLock
        try {
            val latest = tg.findLatestIndex(prefs.mainChatId)
            if (latest != null && latest.first != prefs.lastBackupMsgId) applyRemote(downloadIndex(latest.second), latest.first)
        } catch (e: Exception) { Log.w(TAG, "check remote before backup", e) }
        val old = prefs.lastBackupMsgId
        val json = index.toJSON()
        val dir = File(ctx.cacheDir, "idx-" + System.nanoTime()).apply { mkdirs() }
        val f = File(dir, Tg.INDEX_FILE_NAME)
        f.writeText(Json.stringify(json), Charsets.UTF_8)
        try {
            val id = tg.uploadDocument(prefs.mainChatId, f, "${Tg.CHANNEL_MARK} índice rev ${json["rev"]}")
            tg.pin(prefs.mainChatId, id)
            prefs.lastBackupMsgId = id
            prefs.lastIndexSaveAt = System.currentTimeMillis()
            writeBase(json)
            if (old != 0L && old != id) try { tg.deleteMessages(prefs.mainChatId, listOf(old)) } catch (_: Exception) {}
            refreshStats()
        } finally { dir.deleteRecursively() }
    }

    // ---------- browsing ----------
    fun get(path: String): JObj? = index.get(path)

    fun list(path: String): List<JObj> {
        val real = index.list(path)
        val have = real.map { Paths.keyOf(it.str("path")) }.toHashSet()
        val extra = pending.values.filter { Paths.keyOf(Paths.parentOf(it.path)) == Paths.keyOf(path) && Paths.keyOf(it.path) !in have }
            .map { jobj("path" to it.path, "type" to "file", "size" to it.temp.length(), "mtime" to it.temp.lastModified(), "pending" to true) }
        return (real + extra).sortedWith(compareBy<JObj>({ it.str("type") != "dir" }, { Paths.baseOf(it.str("path")!!).lowercase() }))
    }

    fun isDir(n: JObj?) = n?.str("type") == "dir"

    fun freePath(p: String): String {
        if (index.get(p) == null && !pending.containsKey(Paths.keyOf(p))) return Paths.norm(p)
        val ext = Paths.extOf(p)
        val base = Paths.norm(p).dropLast(ext.length)
        var i = 2
        while (true) { val c = "$base ($i)$ext"; if (index.get(c) == null && !pending.containsKey(Paths.keyOf(c))) return c; i++ }
    }

    // ---------- changes ----------
    suspend fun mkdir(path: String): JObj { awaitReady(); return index.mkdir(path) }

    suspend fun delete(path: String) {
        awaitReady()
        val removed = index.remove(path)
        deleteOrphans(removed)
        deleteOffline(path)
    }

    suspend fun move(from: String, to: String) { awaitReady(); deleteOrphans(index.move(from, to, false)) }
    suspend fun copy(from: String, to: String) { awaitReady(); deleteOrphans(index.copy(from, to, false)) }

    /** Deletes messages no file uses any more — only in the drive's own channels; synced chats are never touched. */
    private suspend fun deleteOrphans(parts: List<JObj>) {
        if (parts.isEmpty()) return
        val used = index.usedTags()
        val groups = HashMap<Long, MutableList<Long>>()
        for (x in parts) {
            val chat = x.obj("chat")
            if (chat != null && !x.bool("dono")) continue
            if (IndexStore.partTag(x) in used) continue
            val chatId = tg.chatIdOfRef(chat)
            groups.getOrPut(chatId) { ArrayList() }.add(x.long("msgId") ?: continue)
        }
        for ((chatId, ids) in groups) try { tg.deleteMessages(chatId, ids) } catch (e: Exception) { Log.w(TAG, "delete orphans", e) }
    }

    /** Top folder's channel (folders = private channels, created by the PC app). null = main storage channel. */
    private fun channelFor(path: String): JObj? {
        val seg = Paths.norm(path).split('/').getOrNull(1) ?: return null
        val top = "/$seg"
        if (Paths.keyOf(top) == Paths.keyOf(Paths.TELEGRAM_ROOT) || Paths.keyOf(path) == Paths.keyOf(top)) return null
        val e = index.meta.obj("pastas")?.obj(Paths.keyOf(top)) ?: return null
        if (e.bool("off")) return null
        return e.obj("ref")?.let { deepCopy(it) as JObj }
    }

    /**
     * Uploads [input] as [destPath]. Big files are split in parts below 2 GB, exactly like the PC.
     * Returns the final path.
     */
    suspend fun upload(input: InputStream, destPath: String, sizeHint: Long, mtime: Long? = null): String {
        awaitReady()
        val path = Paths.norm(destPath)
        index.mkdirp(Paths.parentOf(path), true)
        val name = Paths.baseOf(path)
        val t = transfers.add(Transfer.Kind.UP, name, sizeHint)
        val work = File(ctx.cacheDir, "up-" + System.nanoTime()).apply { mkdirs() }
        try {
            // 1) split into temporary part files
            val files = ArrayList<File>()
            var total = 0L
            input.use { ins ->
                val buf = ByteArray(1 shl 20)
                var cur: OutputStream? = null; var curSize = 0L
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    var off = 0
                    while (off < n) {
                        if (cur == null) { val f = File(work, "p${files.size}"); files.add(f); cur = f.outputStream().buffered(1 shl 20); curSize = 0 }
                        val take = minOf((n - off).toLong(), PART_SIZE - curSize).toInt()
                        cur.write(buf, off, take); off += take; curSize += take; total += take
                        if (curSize >= PART_SIZE) { cur.close(); cur = null }
                    }
                }
                cur?.close()
            }
            if (files.isEmpty()) files.add(File(work, "p0").apply { writeBytes(ByteArray(0)) })
            transfers.update(t.id, total = total)
            // 2) upload parts (named like the PC: "name.parte001" when split)
            val ref = channelFor(path)
            val chatId = tg.chatIdOfRef(ref)
            val parts = ArrayList<JObj>()
            var sent = 0L
            try {
                for ((i, f) in files.withIndex()) {
                    val sz = f.length()
                    if (sz == 0L && files.size > 1) continue
                    val partName = if (files.size > 1) "$name.parte${(i + 1).toString().padStart(3, '0')}" else name
                    val named = File(work, "n$i").apply { mkdirs() }.let { File(it, Paths.safeName(partName)) }
                    f.renameTo(named)
                    val caption = "📁 $path" + if (files.size > 1) " (parte ${i + 1}/${files.size})" else ""
                    val base = sent
                    val msgId = tg.uploadDocument(chatId, named, caption) { up -> transfers.update(t.id, done = base + up) }
                    sent += sz
                    transfers.update(t.id, done = sent)
                    parts.add(if (ref != null) jobj("msgId" to msgId, "size" to sz, "chat" to ref, "dono" to true) else jobj("msgId" to msgId, "size" to sz))
                }
            } catch (e: Exception) {
                if (parts.isNotEmpty()) try { tg.deleteMessages(chatId, parts.map { it.long("msgId")!! }) } catch (_: Exception) {}
                throw e
            }
            // 3) index, then delete the old version if nothing else uses it
            val old = index.putFile(path, total, parts, mtime)
            deleteOrphans(old)
            transfers.finish(t.id)
            return path
        } catch (e: Exception) {
            transfers.fail(t.id, e.message); throw e
        } finally { work.deleteRecursively() }
    }

    // ---------- reading ----------
    private suspend fun messageOf(part: JObj): JObj {
        val chatId = tg.chatIdOfRef(part.obj("chat"))
        val sid = part.long("msgId") ?: throw DriveException("ENOENT", "Bad part")
        val key = "$chatId:$sid"
        msgCache[key]?.let { (at, m) -> if (System.currentTimeMillis() - at < 30 * 60_000) return m }
        val m = tg.getMessage(chatId, sid) ?: throw DriveException("ENOENT", "Message $sid not found (was it deleted on Telegram?)")
        msgCache[key] = System.currentTimeMillis() to m
        return m
    }

    private suspend fun fileIdOf(part: JObj): Int {
        val m = messageOf(part)
        return (tg.fileOfMessage(m, part.str("thumb")) ?: throw DriveException("ENOENT", "No file in message")).id
    }

    /** Reads bytes of a drive file across its parts (used to stream to other apps). */
    suspend fun readRange(node: JObj, offset: Long, count: Int): ByteArray {
        val parts = node.list("parts")?.mapNotNull { it.asObj() } ?: return ByteArray(0)
        val out = java.io.ByteArrayOutputStream(count)
        var pos = 0L
        var want = count.toLong()
        var off = offset
        for (p in parts) {
            val sz = p.long("size") ?: 0
            if (want <= 0) break
            if (off < pos + sz) {
                val inPart = off - pos
                val n = minOf(want, sz - inPart).toInt()
                val bytes = tg.readRange(fileIdOf(p), inPart, n)
                out.write(bytes)
                if (bytes.size < n) break
                off += n; want -= n
            }
            pos += sz
        }
        return out.toByteArray()
    }

    /** Writes a whole drive file to [out]; parts are downloaded one by one and freed after copying. */
    suspend fun writeTo(node: JObj, out: OutputStream, onProgress: (Long) -> Unit) {
        val parts = node.list("parts")?.mapNotNull { it.asObj() } ?: emptyList()
        var done = 0L
        for (p in parts) {
            val fid = fileIdOf(p)
            val base = done
            val local = tg.downloadWhole(fid, 8) { d -> onProgress(base + d) }
            File(local).inputStream().use { it.copyTo(out, 1 shl 20) }
            done += p.long("size") ?: File(local).length()
            onProgress(done)
            tg.deleteLocal(fid)
        }
        out.flush()
    }

    // ---------- offline copies ----------
    fun offlineFile(path: String): File = File(ctx.filesDir, "offline" + Paths.norm(path))

    /** Offline copy if it exists and is complete, else null. */
    fun offlineCopy(node: JObj): File? {
        val f = offlineFile(node.str("path")!!)
        return if (f.exists() && f.length() == (node.long("size") ?: -1)) f else null
    }

    private fun deleteOffline(path: String) {
        offlineFile(path).deleteRecursively()
        val k = Paths.keyOf(path)
        prefs.offlinePaths = prefs.offlinePaths.filterNot { Paths.keyOf(it) == k || Paths.keyOf(it).startsWith("$k/") }.toSet()
    }

    // ---------- downloads to the phone ----------
    enum class DownloadMode { COPY, OFFLINE }

    data class FolderPlan(val files: Int, val subfolders: Int, val bytes: Long, val freeBytes: Long)

    fun plan(path: String): FolderPlan {
        val n = index.get(path)
        val files = if (isDir(n)) index.filesUnder(path) else listOfNotNull(n)
        var dirs = 0
        if (isDir(n)) { fun walk(p: String) { for (c in index.list(p)) if (isDir(c)) { dirs++; walk(c.str("path")!!) } }; walk(path) }
        val free = try { StatFs(ctx.filesDir.path).availableBytes } catch (_: Exception) { 0L }
        return FolderPlan(files.size, dirs, files.sumOf { it.long("size") ?: 0 }, free)
    }

    /** Downloads a file or a whole folder (with its structure) to the phone, or keeps it offline. */
    fun download(path: String, mode: DownloadMode) = scope.launch {
        val node = index.get(path) ?: return@launch
        val files = if (isDir(node)) index.filesUnder(path) else listOf(node)
        val rootParent = Paths.parentOf(Paths.norm(path))
        val total = files.sumOf { it.long("size") ?: 0 }
        val t = transfers.add(Transfer.Kind.DOWN, Paths.baseOf(path).ifEmpty { "Anand_PB_Storage" } + if (isDir(node)) "/" else "", total, files.size)
        try {
            awaitReady()
            // several files at once ("Parallel downloads" setting); each file's parts stay in order
            val perFile = ConcurrentHashMap<Int, Long>()
            val finished = java.util.concurrent.atomic.AtomicInteger(0)
            val gate = kotlinx.coroutines.sync.Semaphore(prefs.parallelDownloads)
            fun report() = transfers.update(t.id, done = perFile.values.sum(), filesDone = finished.get())
            kotlinx.coroutines.coroutineScope {
                for ((i, f) in files.withIndex()) launch {
                    gate.acquire()
                    try {
                        val fp = f.str("path")!!
                        val rel = if (prefs.keepStructure || !isDir(node)) fp.removePrefix(if (rootParent == "/") "" else rootParent).trimStart('/') else Paths.baseOf(fp)
                        val progress: (Long) -> Unit = { d -> perFile[i] = d; report() }
                        when (mode) {
                            DownloadMode.COPY -> Saver.save(ctx, prefs, rel, Paths.mimeOf(fp)) { out -> writeTo(f, out, progress) }
                            DownloadMode.OFFLINE -> {
                                val dest = offlineFile(fp); dest.parentFile?.mkdirs()
                                val tmp = File(dest.path + ".part")
                                tmp.outputStream().buffered(1 shl 20).use { writeTo(f, it, progress) }
                                tmp.renameTo(dest)
                                synchronized(prefs) { prefs.offlinePaths = prefs.offlinePaths + fp }
                            }
                        }
                        perFile[i] = f.long("size") ?: 0
                        finished.incrementAndGet()
                        report()
                    } finally { gate.release() }
                }
            }
            transfers.finish(t.id)
            tg.trimCache(prefs.maxCacheGb * 1024L * 1024 * 1024)
        } catch (e: Exception) {
            Log.e(TAG, "download", e)
            transfers.fail(t.id, e.message)
        }
    }

    // ---------- previews (thumbnails) ----------
    private val previewDir get() = File(ctx.cacheDir, "previews").apply { mkdirs() }

    suspend fun thumbnail(node: JObj): File? {
        val first = node.list("parts")?.firstOrNull()?.asObj() ?: return null
        val key = IndexStore.partTag(first).replace(':', '_').replace('/', '_')
        val f = File(previewDir, "$key.jpg")
        if (f.exists()) { f.setLastModified(System.currentTimeMillis()); return f }
        val m = try { messageOf(first) } catch (_: Exception) { return null }
        val th = tg.thumbnailOfMessage(m) ?: return null
        val local = try { tg.downloadWhole(th.id, 16) } catch (_: Exception) { return null }
        File(local).copyTo(f, overwrite = true)
        trimPreviews()
        return f
    }

    fun previewStats(): Pair<Long, Int> { val l = previewDir.listFiles() ?: emptyArray(); return l.sumOf { it.length() } to l.size }

    private fun trimPreviews() {
        val l = (previewDir.listFiles() ?: return).sortedBy { it.lastModified() }
        var total = l.sumOf { it.length() }
        for (f in l) { if (total <= PREVIEW_MAX) break; total -= f.length(); f.delete() }
    }

    fun clearPreviews() { previewDir.deleteRecursively() }

    suspend fun clearCache() {
        tg.trimCache(0, clearAll = true)
        msgCache.clear()
    }

    // ---------- chats to sync (like the PC's Sync tab) ----------
    data class SyncChat(val key: String, val title: String, val kind: String, val ref: JObj, val on: Boolean, val synced: Boolean, val creator: Boolean)

    suspend fun conversations(): List<SyncChat> {
        awaitReady()
        val pastaIds = index.meta.obj("pastas")?.values?.mapNotNull { it.asObj()?.obj("ref")?.get("id")?.toString() }?.toSet() ?: emptySet()
        val saved = index.meta.obj("sync")?.obj("chats")
        return tg.listConversations()
            .filterNot { c -> c.ref.str("type") == "channel" && (c.ref["id"].toString() in pastaIds || (c.kind == "canal" && c.creator && c.private)) }
            .map { c ->
                val s = saved?.obj(c.key)
                val on = if (s != null) s.bool("on") else (saved == null && (c.kind == "salvas" || c.creator))
                SyncChat(c.key, c.title, c.kind, s?.obj("ref") ?: c.ref, on, (s?.long("lastId") ?: 0) > 0, c.creator)
            }
    }

    fun saveSyncChoice(chats: List<SyncChat>) {
        val meta = index.meta
        val sync = meta.obj("sync") ?: JObj().also { meta["sync"] = it }
        val map = sync.obj("chats") ?: JObj().also { sync["chats"] = it }
        for (c in chats) {
            val old = map.obj(c.key)
            if (old != null && old.bool("on") == c.on && old.str("title") == c.title) continue
            if (old == null && !c.on) continue
            val e = JObj(); old?.let { e.putAll(it) }
            e["key"] = c.key; e["title"] = c.title; e["kind"] = c.kind; e["ref"] = old?.obj("ref") ?: c.ref
            e["on"] = c.on; e["at"] = System.currentTimeMillis()
            map[c.key] = e
        }
        index.changed()
    }

    fun lastSync(): Long = index.meta.obj("sync")?.long("ultimo") ?: 0
    fun selectedChats(): Int = index.meta.obj("sync")?.obj("chats")?.values?.count { it.asObj()?.bool("on") == true } ?: 0

    /** Brings new files from the selected chats into /Telegram (nothing is re-uploaded). */
    suspend fun syncChats(): Int = syncLock.withLock {
        awaitReady()
        try { refreshRemote() } catch (_: Exception) {}
        _status.value = _status.value.copy(syncing = true, syncProgress = "")
        try {
            val meta = index.meta
            val sync = meta.obj("sync") ?: JObj().also { meta["sync"] = it }
            val chats = (sync.obj("chats")?.values ?: emptyList<Any?>()).mapNotNull { it.asObj() }.filter { it.bool("on") }
            val known = HashSet<String>()
            for (n in index.nodes.values) if (n.str("type") == "file") for (pt in n.list("parts") ?: emptyList<Any?>()) pt.asObj()?.let { if (it.obj("chat") != null) known.add(IndexStore.partTag(it)) }
            var total = 0
            for (c in chats) {
                val ref = c.obj("ref") ?: continue
                val title = c.str("title") ?: "Conversa"
                val folder = "${Paths.TELEGRAM_ROOT}/${Paths.safeName(title, "Conversa")}"
                val ck = IndexStore.refKey(ref)
                var maxId = c.long("lastId") ?: 0
                var news = 0; var seen = 0
                tg.scanMedia(ref, maxId) { m ->
                    seen++
                    val sid = Tg.serverMsgId(m.long("id") ?: 0)
                    if (sid > maxId) maxId = sid
                    val info = tg.mediaInfo(m) ?: return@scanMedia
                    if ("$ck:$sid" in known) return@scanMedia
                    val dir = "$folder/${Paths.category(info.name, info.mime)}"
                    index.mkdirp(dir, true)
                    val p = freePath("$dir/${Paths.safeName(info.name, "arquivo_$sid")}")
                    val part = jobj("msgId" to sid, "size" to info.size, "chat" to deepCopy(ref))
                    if (info.thumb != null) part["thumb"] = info.thumb
                    index.putFile(p, info.size, listOf(part), (m.long("date") ?: 0) * 1000, notify = false)
                    known.add("$ck:$sid")
                    news++; total++
                    if (news % 10 == 0) _status.value = _status.value.copy(syncProgress = "$title · $news / $seen")
                }
                c["lastId"] = maxId
                c["sinc"] = System.currentTimeMillis()
                index.changed()
            }
            sync["ultimo"] = System.currentTimeMillis()
            index.changed()
            total
        } finally { _status.value = _status.value.copy(syncing = false, syncProgress = "") }
    }

    // ---------- camera backup ----------
    /** Uploads new photos and videos from the phone's camera to /Camera. */
    suspend fun backupCamera(): Int {
        awaitReady()
        var since = prefs.cameraBackupSince
        if (since == 0L) { prefs.cameraBackupSince = System.currentTimeMillis() / 1000; return 0 } // start from now
        var n = 0
        val sources = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        )
        for (src in sources) {
            val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED)
            val c = ctx.contentResolver.query(src, proj, "${MediaStore.MediaColumns.DATE_ADDED} > ?", arrayOf(prefs.cameraBackupSince.toString()),
                "${MediaStore.MediaColumns.DATE_ADDED} ASC") ?: continue
            c.use {
                while (it.moveToNext()) {
                    val id = it.getLong(0); val name = it.getString(1) ?: "IMG_$id.jpg"; val size = it.getLong(2); val added = it.getLong(3)
                    val uri: Uri = ContentUris.withAppendedId(src, id)
                    val dest = "/Camera/${Paths.safeName(name)}"
                    val existing = index.get(dest)
                    if (existing == null || (existing.long("size") ?: -1) != size) {
                        val ins = ctx.contentResolver.openInputStream(uri) ?: continue
                        upload(ins, if (existing == null) dest else freePath(dest), size, added * 1000)
                        n++
                    }
                    if (added > since) since = added
                }
            }
        }
        prefs.cameraBackupSince = since
        return n
    }

    // ---------- account ----------
    suspend fun signOut() {
        try { backupNow() } catch (_: Exception) {}
        tg.logOut()
        prefs.clearAccount()
        index.fromJSON(jobj("rev" to 0L, "nodes" to ArrayList<Any?>()))
        index.saveNow()
        baseFile.delete()
        File(ctx.filesDir, "offline").deleteRecursively()
        clearPreviews()
        _status.value = DriveStatus()
        startJob = null
        loopJob?.cancel()
        PbProvider.notifyRoots(ctx)
    }

    fun androidVersionHasScopedDownloads() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
}
