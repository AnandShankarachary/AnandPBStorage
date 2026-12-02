package com.anand.pbstorage.core

import com.anand.pbstorage.core.Paths.keyOf

/**
 * 3-way merge of indexes between devices (base = last index we saw on Telegram, local, remote).
 * Port of mesclarIndices / mesclarMeta from the PC app (sync.js); keep them in step.
 */
object Merge {
    private fun signature(n: JObj?): String? = when {
        n == null -> null
        n.str("type") == "dir" -> "d"
        else -> Json.stringify(listOf(n["size"], n["parts"], n["mtime"]))
    }

    data class Result(val json: JObj, val sameAsRemote: Boolean)

    fun mergeIndexes(base: JObj?, local: JObj?, remote: JObj?): Result {
        fun map(j: JObj?): LinkedHashMap<String, JObj> {
            val m = LinkedHashMap<String, JObj>()
            for (x in j?.list("nodes") ?: emptyList<Any?>()) {
                val n = x.asObj() ?: continue
                val p = n.str("path") ?: continue
                if (p != "/") m[keyOf(p)] = n
            }
            return m
        }
        val b = map(base); val l = map(local); val r = map(remote)
        val out = LinkedHashMap<String, JObj>()
        val keys = LinkedHashSet<String>().apply { addAll(l.keys); addAll(r.keys) }
        for (k in keys) {
            val bn = b[k]; val ln = l[k]; val rn = r[k]
            val sb = signature(bn); val sl = signature(ln); val sr = signature(rn)
            val pick: JObj? = if (ln != null && rn != null) {
                when {
                    sl == sr -> ln
                    sl == sb -> rn
                    sr == sb -> ln
                    else -> if ((rn.long("mtime") ?: 0) > (ln.long("mtime") ?: 0)) rn else ln
                }
            } else if (ln != null) {
                if (bn != null && sl == sb) null else ln   // deleted on the other device
            } else {
                if (bn != null && sr == sb) null else rn   // deleted on this device
            }
            if (pick != null) out[k] = pick
        }
        val meta = mergeMeta(base?.obj("meta"), local?.obj("meta"), remote?.obj("meta"))
        val nodes = ArrayList<Any?>(out.values)
        var same = nodes.size == r.size && out.values.all { signature(r[keyOf(it.str("path"))]) == signature(it) }
        if (same) {
            same = Json.stringify(meta.obj("sync")?.obj("chats") ?: JObj()) == Json.stringify(remote?.obj("meta")?.obj("sync")?.obj("chats") ?: JObj()) &&
                Json.stringify(meta.obj("pastas") ?: JObj()) == Json.stringify(remote?.obj("meta")?.obj("pastas") ?: JObj())
        }
        val rev = maxOf(local?.long("rev") ?: 0, remote?.long("rev") ?: 0) + (if (same) 0 else 1)
        return Result(jobj("app" to "xerife-teledisco", "version" to 1L, "rev" to rev, "nodes" to nodes, "meta" to meta), same)
    }

    fun mergeMeta(base: JObj?, local: JObj?, remote: JObj?): JObj {
        val out = JObj()
        remote?.let { out.putAll(it) }
        local?.let { out.putAll(it) }
        val cb = base?.obj("sync")?.obj("chats") ?: JObj()
        val cl = local?.obj("sync")?.obj("chats") ?: JObj()
        val cr = remote?.obj("sync")?.obj("chats") ?: JObj()
        val chats = JObj()
        for (k in LinkedHashSet<String>().apply { addAll(cl.keys); addAll(cr.keys) }) {
            val l = cl.obj(k); val r = cr.obj(k)
            val esc: JObj = if (l == null) r!! else if (r == null) l else if ((l.long("at") ?: 0) >= (r.long("at") ?: 0)) l else r
            val copy = JObj().apply { putAll(esc) }
            copy["lastId"] = maxOf(l?.long("lastId") ?: 0, r?.long("lastId") ?: 0, cb.obj(k)?.long("lastId") ?: 0)
            chats[k] = copy
        }
        val sync = JObj()
        remote?.obj("sync")?.let { sync.putAll(it) }
        local?.obj("sync")?.let { sync.putAll(it) }
        sync["chats"] = chats
        out["sync"] = sync

        // folders = channels: merged per channel (newest wins; lastId = highest)
        val byChannel = LinkedHashMap<String, JObj>()
        for (side in listOf(base?.obj("pastas"), remote?.obj("pastas"), local?.obj("pastas"))) {
            for (v in side?.values ?: emptyList<Any?>()) {
                val e = v.asObj() ?: continue
                val ref = e.obj("ref") ?: continue
                val id = ref["id"].toString()
                val cur = byChannel[id]
                val lastId = maxOf(cur?.long("lastId") ?: 0, e.long("lastId") ?: 0)
                val chosen = if (cur == null || (e.long("at") ?: 0) >= (cur.long("at") ?: 0)) e else cur
                byChannel[id] = JObj().apply { putAll(chosen); put("lastId", lastId) }
            }
        }
        val ids = LinkedHashSet<String>()
        for (side in listOf(local?.obj("pastas"), remote?.obj("pastas")))
            for (v in side?.values ?: emptyList<Any?>()) v.asObj()?.obj("ref")?.let { ids.add(it["id"].toString()) }
        val pastas = JObj()
        for (id in ids) { val e = byChannel[id]!!; pastas[keyOf(e.str("path"))] = e }
        out["pastas"] = pastas
        return out
    }
}
