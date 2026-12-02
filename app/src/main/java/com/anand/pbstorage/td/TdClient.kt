package com.anand.pbstorage.td

import android.util.Log
import com.anand.pbstorage.core.JObj
import com.anand.pbstorage.core.Json
import com.anand.pbstorage.core.asObj
import com.anand.pbstorage.core.int
import com.anand.pbstorage.core.str
import com.sun.jna.Library
import com.sun.jna.Native
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** TDLib's JSON interface (libtdjson.so), loaded through JNA. */
interface TdJsonLib : Library {
    fun td_create_client_id(): Int
    fun td_send(client_id: Int, request: String)
    fun td_receive(timeout: Double): String?
    fun td_execute(request: String): String?
}

class TdError(val code: Int, message: String) : Exception(message)

/**
 * One TDLib client. Requests are JSON objects; responses are matched by "@extra".
 * Everything else that arrives is an update: it goes to [handler] (set before the client starts, so none is missed)
 * and is also published on [updates].
 */
class TdClient(private val handler: (TdClient, JObj) -> Unit) {
    companion object {
        private const val TAG = "TdClient"
        val lib: TdJsonLib by lazy {
            System.setProperty("jna.encoding", "UTF-8")
            System.loadLibrary("tdjson") // load from the app's lib folder first, then bind with JNA
            Native.load("tdjson", TdJsonLib::class.java)
        }

        /** Clients currently alive; one receive thread serves all of them (TDLib requirement). */
        private val clients = ConcurrentHashMap<Int, TdClient>()
        @Volatile private var loopStarted = false

        private fun ensureLoop() {
            synchronized(this) {
                if (loopStarted) return
                loopStarted = true
                lib.td_execute(Json.stringify(mapOf("@type" to "setLogVerbosityLevel", "new_verbosity_level" to 1)))
                Thread({
                    while (true) {
                        val s = try { lib.td_receive(1.0) } catch (t: Throwable) { Log.e(TAG, "receive", t); null } ?: continue
                        val o = try { Json.parse(s).asObj() } catch (e: Exception) { null } ?: continue
                        val cid = o.int("@client_id") ?: continue
                        clients[cid]?.dispatch(o)
                    }
                }, "tdlib-receive").apply { isDaemon = true; start() }
            }
        }
    }

    val id: Int
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JObj>>()
    private val seq = AtomicLong(1)
    private val _updates = MutableSharedFlow<JObj>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val updates: SharedFlow<JObj> = _updates

    init {
        id = lib.td_create_client_id()
        clients[id] = this
        ensureLoop()
        // any request starts the client; this one also tells us the current auth state
        lib.td_send(id, Json.stringify(mapOf("@type" to "getOption", "name" to "version")))
    }

    private fun dispatch(o: JObj) {
        val extra = o["@extra"]?.toString()
        if (extra != null) {
            pending.remove(extra)?.complete(o)
            return
        }
        try { handler(this, o) } catch (e: Exception) { Log.e(TAG, "update handler", e) }
        _updates.tryEmit(o)
    }

    /** Sends a request and waits for its answer. Throws [TdError] on TDLib errors. */
    suspend fun send(req: Map<String, Any?>, timeoutMs: Long = 120_000): JObj {
        val extra = "r" + seq.getAndIncrement()
        val d = CompletableDeferred<JObj>()
        pending[extra] = d
        val body = LinkedHashMap<String, Any?>(req)
        body["@extra"] = extra
        lib.td_send(id, Json.stringify(body))
        val r = try { withTimeout(timeoutMs) { d.await() } } finally { pending.remove(extra) }
        if (r.str("@type") == "error") throw TdError(r.int("code") ?: 0, r.str("message") ?: "TDLib error")
        return r
    }

    /** Fire-and-forget. */
    fun post(req: Map<String, Any?>) { lib.td_send(id, Json.stringify(req)) }

    fun forget() { clients.remove(id) }
}

/** Short builder: td("getChat", "chat_id" to 1L) */
fun td(type: String, vararg pairs: Pair<String, Any?>): Map<String, Any?> =
    LinkedHashMap<String, Any?>().apply { put("@type", type); for ((k, v) in pairs) put(k, v) }
