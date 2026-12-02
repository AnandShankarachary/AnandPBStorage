package com.anand.pbstorage.core

import com.anand.pbstorage.core.Paths.baseOf
import com.anand.pbstorage.core.Paths.keyOf
import com.anand.pbstorage.core.Paths.norm
import com.anand.pbstorage.core.Paths.parentOf
import java.io.File

class DriveException(val code: String, message: String) : Exception(message)

/**
 * The drive's index: folder tree -> Telegram messages.
 * Same format as the PC app's IndexStore (index-store.js), so both read and write the same file.
 * Nodes are kept as raw JSON objects so any field the PC adds is preserved.
 *
 * Node: { path, type: "dir"|"file", size?, parts?: [ {msgId, size, chat?, dono?, thumb?} ], mtime, ctime }
 */
class IndexStore(private val file: File?) {
    val nodes = LinkedHashMap<String, JObj>()            // key -> node
    private val children = HashMap<String, LinkedHashSet<String>>() // folder key -> child keys
    var rev: Long = 0
    var meta: JObj = JObj()
    var onChange: (() -> Unit)? = null

    init { reset() }

    @Synchronized
    private fun reset() {
        nodes.clear(); children.clear(); meta = JObj()
        val now = System.currentTimeMillis()
        nodes["/"] = jobj("path" to "/", "type" to "dir", "mtime" to now, "ctime" to now)
        children["/"] = LinkedHashSet()
    }

    @Synchronized
    fun load(): Boolean = try {
        val f = file ?: return false
        if (!f.exists()) false else { fromJSON(Json.obj(f.readText(Charsets.UTF_8))); true }
    } catch (e: Exception) { false }

    @Synchronized
    fun fromJSON(data: JObj) {
        reset()
        rev = data.long("rev") ?: 0
        meta = data.obj("meta") ?: JObj()
        val list = (data.list("nodes") ?: mutableListOf()).mapNotNull { it.asObj() }
            .sortedBy { (it.str("path") ?: "").length }
        for (n in list) {
            if (n.str("path") == "/" || n.str("path") == null) continue
            insert(n)
        }
    }

    @Synchronized
    fun toJSON(): JObj = jobj(
        "app" to "xerife-teledisco", "version" to 1L, "rev" to rev, "savedAt" to System.currentTimeMillis(),
        "nodes" to ArrayList<Any?>(nodes.values), "meta" to meta,
    )

    private fun insert(node: JObj) {
        val p = node.str("path")!!
        val k = keyOf(p)
        val pk = keyOf(parentOf(p))
        if (!nodes.containsKey(pk)) mkdirp(parentOf(p), true)
        val siblings = children[pk] ?: throw DriveException("ENOTDIR", "Not a folder: " + parentOf(p))
        nodes[k] = node
        siblings.add(k)
        if (node.str("type") == "dir" && !children.containsKey(k)) children[k] = LinkedHashSet()
    }

    fun changed() {
        synchronized(this) { rev++ }
        saveNow()
        onChange?.invoke()
    }

    @Synchronized
    fun saveNow() {
        val f = file ?: return
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(Json.stringify(toJSON()), Charsets.UTF_8)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    @Synchronized fun get(p: String): JObj? = nodes[keyOf(p)]

    @Synchronized
    fun list(p: String): List<JObj> = children[keyOf(p)]?.mapNotNull { nodes[it] } ?: emptyList()

    @Synchronized
    fun mkdirp(p: String, silent: Boolean = false): JObj {
        val n = norm(p)
        if (n == "/") return nodes["/"]!!
        get(n)?.let {
            if (it.str("type") != "dir") throw DriveException("ENOTDIR", "A file with that name already exists")
            return it
        }
        mkdirp(parentOf(n), true)
        val now = System.currentTimeMillis()
        val node = jobj("path" to n, "type" to "dir", "mtime" to now, "ctime" to now)
        insert(node)
        if (!silent) changed() else rev++
        return node
    }

    fun mkdir(p: String): JObj {
        val node: JObj
        synchronized(this) {
            val n = norm(p)
            if (get(n) != null) throw DriveException("EEXIST", "Already exists")
            val parent = get(parentOf(n))
            if (parent == null || parent.str("type") != "dir") throw DriveException("ENOENT", "Parent folder does not exist")
            node = mkdirp(n, true)
        }
        changed()
        return node
    }

    /** Writes/updates a file. Returns the old parts (to delete on Telegram if nothing else uses them). */
    fun putFile(p: String, size: Long, parts: List<JObj>, mtime: Long? = null, notify: Boolean = true): List<JObj> {
        val old: JObj?
        synchronized(this) {
            val n = norm(p)
            val parent = get(parentOf(n))
            if (parent == null || parent.str("type") != "dir") throw DriveException("ENOENT", "Parent folder does not exist")
            old = get(n)
            if (old != null && old.str("type") == "dir") throw DriveException("EISDIR", "It is a folder")
            val now = System.currentTimeMillis()
            val node = jobj(
                "path" to (old?.str("path") ?: n), "type" to "file", "size" to size, "parts" to ArrayList<Any?>(parts),
                "mtime" to (mtime ?: now), "ctime" to (old?.long("ctime") ?: now),
            )
            if (old != null) nodes[keyOf(n)] = node else insert(node)
        }
        if (notify) changed() else synchronized(this) { rev++ }
        return old?.list("parts")?.mapNotNull { it.asObj() } ?: emptyList()
    }

    /** Removes a file or folder (recursive). Returns all removed parts. */
    fun remove(p: String): List<JObj> {
        val removed = ArrayList<JObj>()
        synchronized(this) {
            val k = keyOf(p)
            if (k == "/") throw DriveException("EPERM", "Cannot delete the root")
            val node = nodes[k] ?: throw DriveException("ENOENT", "Not found")
            fun walk(key: String) {
                val nd = nodes[key] ?: return
                if (nd.str("type") == "dir") for (c in (children[key]?.toList() ?: emptyList())) walk(c)
                else nd.list("parts")?.mapNotNullTo(removed) { it.asObj() }
                nodes.remove(key); children.remove(key)
            }
            walk(k)
            children[keyOf(parentOf(node.str("path")!!))]?.remove(k)
        }
        changed()
        return removed
    }

    /** Move/rename. Only the index changes: nothing is re-uploaded. */
    fun move(from: String, to: String, overwrite: Boolean = false): List<JObj> {
        var removed: List<JObj> = emptyList()
        synchronized(this) {
            val src = get(from) ?: throw DriveException("ENOENT", "Source does not exist")
            val dst = norm(to)
            if (keyOf(dst) == keyOf(from) && src.str("path") == dst) return emptyList()
            if ((keyOf(dst) + "/").startsWith(keyOf(from) + "/") && keyOf(dst) != keyOf(from))
                throw DriveException("EINVAL", "Cannot move a folder into itself")
            val parent = get(parentOf(dst))
            if (parent == null || parent.str("type") != "dir") throw DriveException("ENOENT", "Destination folder does not exist")
            val existing = get(dst)
            if (existing != null && keyOf(dst) != keyOf(from)) {
                if (!overwrite) throw DriveException("EEXIST", "Destination exists")
                removed = removeQuiet(dst)
            }
            val items = ArrayList<JObj>()
            fun walk(key: String) {
                val nd = nodes[key]!!
                items.add(nd)
                if (nd.str("type") == "dir") for (c in children[key] ?: emptySet()) walk(c)
            }
            val srcKey = keyOf(from)
            walk(srcKey)
            val srcPath = src.str("path")!!
            for (nd in items) { val kk = keyOf(nd.str("path")); nodes.remove(kk); children.remove(kk) }
            children[keyOf(parentOf(srcPath))]?.remove(srcKey)
            for (nd in items) {
                nd["path"] = dst + nd.str("path")!!.substring(srcPath.length)
                insert(nd)
            }
        }
        changed()
        return removed
    }

    /** Copy: the copy points at the same Telegram messages (nothing re-uploaded). */
    fun copy(from: String, to: String, overwrite: Boolean = false): List<JObj> {
        var removed: List<JObj> = emptyList()
        synchronized(this) {
            val src = get(from) ?: throw DriveException("ENOENT", "Source does not exist")
            val dst = norm(to)
            if (get(dst) != null) {
                if (!overwrite) throw DriveException("EEXIST", "Destination exists")
                removed = removeQuiet(dst)
            }
            val srcPath = src.str("path")!!
            val items = ArrayList<JObj>()
            fun walk(key: String) {
                val nd = nodes[key]!!
                items.add(nd)
                if (nd.str("type") == "dir") for (c in children[key] ?: emptySet()) walk(c)
            }
            walk(keyOf(from))
            for (nd in items) {
                val c = deepCopy(nd) as JObj
                c["path"] = dst + nd.str("path")!!.substring(srcPath.length)
                insert(c)
            }
        }
        changed()
        return removed
    }

    private fun removeQuiet(p: String): List<JObj> {
        val removed = ArrayList<JObj>()
        val k = keyOf(p)
        val node = nodes[k] ?: return removed
        fun walk(key: String) {
            val nd = nodes[key] ?: return
            if (nd.str("type") == "dir") for (c in (children[key]?.toList() ?: emptyList())) walk(c)
            else nd.list("parts")?.mapNotNullTo(removed) { it.asObj() }
            nodes.remove(key); children.remove(key)
        }
        walk(k)
        children[keyOf(parentOf(node.str("path")!!))]?.remove(k)
        return removed
    }

    /** Messages still used by some file (copies share messages). */
    @Synchronized
    fun usedTags(): Set<String> {
        val s = HashSet<String>()
        for (n in nodes.values) if (n.str("type") == "file") for (pt in n.list("parts") ?: emptyList()) pt.asObj()?.let { s.add(partTag(it)) }
        return s
    }

    data class Stats(val files: Int, val dirs: Int, val bytes: Long)

    @Synchronized
    fun stats(): Stats {
        var files = 0; var dirs = 0; var bytes = 0L
        for (n in nodes.values) if (n.str("type") == "file") { files++; bytes += n.long("size") ?: 0 } else dirs++
        return Stats(files, dirs - 1, bytes)
    }

    /** All files under a folder (recursive), with their paths. */
    @Synchronized
    fun filesUnder(p: String): List<JObj> {
        val out = ArrayList<JObj>()
        fun walk(key: String) {
            val nd = nodes[key] ?: return
            if (nd.str("type") == "dir") for (c in children[key] ?: emptySet()) walk(c) else out.add(nd)
        }
        walk(keyOf(p))
        return out
    }

    @Synchronized
    fun search(q: String, limit: Int = 200): List<JObj> {
        val t = q.lowercase(java.util.Locale.ROOT)
        return nodes.values.asSequence().filter { it.str("path") != "/" && baseOf(it.str("path")!!).lowercase(java.util.Locale.ROOT).contains(t) }.take(limit).toList()
    }

    @Synchronized
    fun recent(limit: Int = 20): List<JObj> =
        nodes.values.filter { it.str("type") == "file" }.sortedByDescending { it.long("mtime") ?: 0 }.take(limit)

    companion object {
        /** Identifies a part's message: "tdc:12" (main channel), "c123:45" (channel), "self:9" (Saved Messages)… */
        fun partTag(pt: JObj): String {
            val chat = pt.obj("chat") ?: return "tdc:" + pt.long("msgId")
            return refKey(chat) + ":" + pt.long("msgId")
        }

        fun refKey(ref: JObj): String = when (ref.str("type")) {
            "self" -> "self"
            "channel" -> "c" + ref["id"]
            "chat" -> "g" + ref["id"]
            else -> "u" + ref["id"]
        }
    }
}
