package com.anand.pbstorage.tg

import android.content.Context
import android.os.Build
import android.util.Log
import com.anand.pbstorage.BuildConfig
import com.anand.pbstorage.Prefs
import com.anand.pbstorage.core.JObj
import com.anand.pbstorage.core.asObj
import com.anand.pbstorage.core.bool
import com.anand.pbstorage.core.int
import com.anand.pbstorage.core.jobj
import com.anand.pbstorage.core.list
import com.anand.pbstorage.core.long
import com.anand.pbstorage.core.obj
import com.anand.pbstorage.core.str
import com.anand.pbstorage.td.TdClient
import com.anand.pbstorage.td.TdError
import com.anand.pbstorage.td.td
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

sealed class AuthState {
    object Starting : AuthState()
    object NeedApiKey : AuthState()
    object WaitPhone : AuthState()
    data class WaitCode(val phone: String, val viaApp: Boolean) : AuthState()
    data class WaitPassword(val hint: String) : AuthState()
    data class Unsupported(val what: String) : AuthState()
    object Ready : AuthState()
    object LoggingOut : AuthState()
}

/** A Telegram file inside a message. */
data class TgFile(val id: Int, val size: Long, val localPath: String?, val complete: Boolean)

/** File info of a message, like infoMidia() on the PC. */
data class MediaInfo(val name: String, val size: Long, val mime: String, val thumb: String?)

/**
 * Telegram session for the app (TDLib). Same storage conventions as the PC app (telegram.js):
 * one private storage channel marked "#teledisco-v1", files as documents, index as a pinned JSON document.
 */
class Tg(private val ctx: Context, private val prefs: Prefs) {
    companion object {
        private const val TAG = "Tg"
        const val CHANNEL_MARK = "#teledisco-v1"
        const val INDEX_FILE_NAME = "teledisco-indice.json"
        /** Titles the storage channel can have (the PC app's original name and the new one). */
        val CHANNEL_TITLES = listOf("Xerife TeleDisco", "Anand_PB_Storage")
        const val NEW_CHANNEL_TITLE = "Anand_PB_Storage"
        private const val SUPERGROUP_BASE = -1000000000000L

        fun chatIdOfSupergroup(id: Long) = SUPERGROUP_BASE - id
        fun supergroupOfChat(chatId: Long) = SUPERGROUP_BASE - chatId
        fun tdMsgId(serverId: Long) = serverId shl 20
        fun serverMsgId(tdId: Long) = tdId shr 20
    }

    @Volatile private var client: TdClient? = null
    private val _auth = MutableStateFlow<AuthState>(AuthState.Starting)
    val auth: StateFlow<AuthState> = _auth
    @Volatile var myId: Long = 0; private set
    @Volatile var myName: String = ""; private set

    private val sendWaiters = ConcurrentHashMap<String, CompletableDeferred<JObj>>()
    private val sendDone = ConcurrentHashMap<String, JObj>()
    private val fileListeners = ConcurrentHashMap<Int, (JObj) -> Unit>()
    private val fileLocks = ConcurrentHashMap<Int, Mutex>()

    fun start() {
        if (client != null) return
        if (!prefs.hasApiKey) { _auth.value = AuthState.NeedApiKey; return }
        client = TdClient { c, u -> onUpdate(c, u) }
    }

    private val td: TdClient get() = client ?: throw IllegalStateException("Telegram not started")

    suspend fun call(req: Map<String, Any?>, timeoutMs: Long = 120_000): JObj = td.send(req, timeoutMs)

    private fun onUpdate(c: TdClient, u: JObj) {
        when (u.str("@type")) {
            "updateAuthorizationState" -> onAuth(c, u.obj("authorization_state") ?: return)
            "updateFile" -> u.obj("file")?.let { f -> f.int("id")?.let { id -> fileListeners[id]?.invoke(f) } }
            "updateMessageSendSucceeded" -> {
                val m = u.obj("message") ?: return
                val key = "${m.long("chat_id")}:${u.long("old_message_id")}"
                val w = sendWaiters.remove(key)
                if (w != null) w.complete(m) else sendDone[key] = m
            }
            "updateMessageSendFailed" -> {
                val m = u.obj("message") ?: return
                val key = "${m.long("chat_id")}:${u.long("old_message_id")}"
                val err = u.obj("error")
                val fail = jobj("@type" to "error", "code" to (err?.long("code") ?: u.long("error_code") ?: 0L),
                    "message" to (err?.str("message") ?: u.str("error_message") ?: "Upload failed"))
                val w = sendWaiters.remove(key)
                if (w != null) w.complete(fail) else sendDone[key] = fail
            }
        }
    }

    private fun onAuth(c: TdClient, st: JObj) {
        when (st.str("@type")) {
            "authorizationStateWaitTdlibParameters" -> {
                val dir = File(ctx.filesDir, "tdlib")
                c.post(td("setTdlibParameters",
                    "use_test_dc" to false,
                    "database_directory" to File(dir, "db").absolutePath,
                    "files_directory" to File(dir, "files").absolutePath,
                    "database_encryption_key" to "",
                    "use_file_database" to true,
                    "use_chat_info_database" to true,
                    "use_message_database" to true,
                    "use_secret_chats" to false,
                    "api_id" to prefs.apiId,
                    "api_hash" to prefs.apiHash,
                    "system_language_code" to Locale.getDefault().language.ifEmpty { "en" },
                    "device_model" to "Anand_PB_Storage (${Build.MODEL})",
                    "system_version" to "Android ${Build.VERSION.RELEASE}",
                    "application_version" to BuildConfig.VERSION_NAME,
                ))
            }
            "authorizationStateWaitPhoneNumber", "authorizationStateWaitOtherDeviceConfirmation" -> _auth.value = AuthState.WaitPhone
            "authorizationStateWaitCode" -> {
                val info = st.obj("code_info")
                val type = info?.obj("type")?.str("@type") ?: ""
                _auth.value = AuthState.WaitCode(info?.str("phone_number") ?: "", type.contains("TelegramMessage"))
            }
            "authorizationStateWaitPassword" -> _auth.value = AuthState.WaitPassword(st.str("password_hint") ?: "")
            "authorizationStateWaitRegistration" -> _auth.value = AuthState.Unsupported("registration")
            "authorizationStateWaitEmailAddress", "authorizationStateWaitEmailCode" -> _auth.value = AuthState.Unsupported("email")
            "authorizationStateReady" -> {
                _auth.value = AuthState.Ready
                Thread { try { kotlinx.coroutines.runBlocking { loadMe() } } catch (e: Exception) { Log.w(TAG, "getMe", e) } }.start()
            }
            "authorizationStateLoggingOut" -> _auth.value = AuthState.LoggingOut
            "authorizationStateClosed" -> {
                c.forget()
                if (client === c) client = null
                _auth.value = AuthState.Starting
                start() // a fresh client asks for the phone number again
            }
        }
    }

    suspend fun awaitReady() { auth.first { it is AuthState.Ready } }

    private suspend fun loadMe() {
        val me = call(td("getMe"))
        myId = me.long("id") ?: 0
        myName = listOfNotNull(me.str("first_name"), me.str("last_name")).joinToString(" ").trim()
    }

    suspend fun me(): Pair<Long, String> { if (myId == 0L) loadMe(); return myId to myName }

    // ---------- sign in ----------
    fun setApiKey(id: Int, hash: String) {
        prefs.apiId = id; prefs.apiHash = hash.trim()
        if (client == null) start()
    }

    suspend fun sendPhone(phone: String) = call(td("setAuthenticationPhoneNumber", "phone_number" to phone, "settings" to null))
    suspend fun sendCode(code: String) = call(td("checkAuthenticationCode", "code" to code.trim()))
    suspend fun sendPassword(pw: String) = call(td("checkAuthenticationPassword", "password" to pw))
    suspend fun logOut() { try { call(td("logOut")) } catch (_: Exception) {} }

    // ---------- chats ----------
    /** Makes sure TDLib knows the chat (it may not be loaded yet after a fresh sign-in). */
    suspend fun ensureChat(chatId: Long): JObj {
        try { return call(td("getChat", "chat_id" to chatId)) } catch (_: TdError) {}
        return when {
            chatId <= SUPERGROUP_BASE -> call(td("createSupergroupChat", "supergroup_id" to supergroupOfChat(chatId), "force" to false))
            chatId < 0 -> call(td("createBasicGroupChat", "basic_group_id" to -chatId, "force" to false))
            else -> call(td("createPrivateChat", "user_id" to chatId, "force" to false))
        }
    }

    /** Chat id of a ref saved in the index: {type: self|channel|chat|user, id}. */
    fun chatIdOfRef(ref: JObj?): Long {
        if (ref == null) return prefs.mainChatId
        val id = ref["id"]?.toString()?.toLongOrNull() ?: 0L
        return when (ref.str("type")) {
            "self" -> myId
            "channel" -> chatIdOfSupergroup(id)
            "chat" -> -id
            else -> id
        }
    }

    private suspend fun loadAllChats() {
        for (list in listOf(td("chatListMain"), td("chatListArchive"))) {
            for (i in 0 until 50) {
                try { call(td("loadChats", "chat_list" to list, "limit" to 100)) } catch (e: TdError) { break }
            }
        }
    }

    private suspend fun allChatIds(): List<Long> {
        loadAllChats()
        val ids = LinkedHashSet<Long>()
        for (list in listOf(td("chatListMain"), td("chatListArchive"))) {
            try {
                val r = call(td("getChats", "chat_list" to list, "limit" to 5000))
                r.list("chat_ids")?.forEach { (it as? Long)?.let(ids::add) }
            } catch (_: TdError) {}
        }
        return ids.toList()
    }

    private suspend fun isCreator(supergroupId: Long): Pair<Boolean, Boolean> { // creator, public
        val sg = call(td("getSupergroup", "supergroup_id" to supergroupId))
        val creator = sg.obj("status")?.str("@type") == "chatMemberStatusCreator"
        val active = sg.obj("usernames")?.list("active_usernames")
        val isPublic = (active != null && active.isNotEmpty()) || !sg.str("username").isNullOrEmpty()
        return creator to isPublic
    }

    /**
     * Finds the storage channel shared with the PC (created by the PC app, marked with #teledisco-v1),
     * or creates a new one. Returns chat id and title.
     */
    suspend fun ensureMainChannel(): Pair<Long, String> {
        val saved = prefs.mainChatId
        if (saved != 0L) {
            try { val c = ensureChat(saved); return saved to (c.str("title") ?: NEW_CHANNEL_TITLE) } catch (e: Exception) { Log.w(TAG, "saved channel invalid", e) }
        }
        val candidates = ArrayList<Pair<Long, String>>()
        for (id in allChatIds()) {
            val chat = try { call(td("getChat", "chat_id" to id)) } catch (_: TdError) { continue }
            val type = chat.obj("type") ?: continue
            if (type.str("@type") != "chatTypeSupergroup" || !type.bool("is_channel")) continue
            candidates.add(id to (chat.str("title") ?: ""))
        }
        // likely names first, then every other channel you created
        candidates.sortBy { if (it.second in CHANNEL_TITLES) 0 else 1 }
        for ((id, title) in candidates) {
            val sgId = supergroupOfChat(id)
            try {
                if (!isCreator(sgId).first) continue
                val full = call(td("getSupergroupFullInfo", "supergroup_id" to sgId))
                if ((full.str("description") ?: "").contains(CHANNEL_MARK)) {
                    prefs.mainChatId = id; prefs.mainChannelTitle = title
                    return id to title
                }
            } catch (_: TdError) {}
        }
        val chat = call(td("createNewSupergroupChat",
            "title" to NEW_CHANNEL_TITLE, "is_forum" to false, "is_channel" to true,
            "description" to "Anand_PB_Storage drive storage. Do not delete messages here. $CHANNEL_MARK",
            "location" to null, "message_auto_delete_time" to 0, "for_import" to false))
        val id = chat.long("id")!!
        prefs.mainChatId = id; prefs.mainChannelTitle = NEW_CHANNEL_TITLE
        return id to NEW_CHANNEL_TITLE
    }

    // ---------- messages and files ----------
    suspend fun getMessage(chatId: Long, serverId: Long): JObj? = try {
        ensureChat(chatId)
        call(td("getMessage", "chat_id" to chatId, "message_id" to tdMsgId(serverId)))
    } catch (e: TdError) { if (e.code == 404 || e.code == 400) null else throw e }

    private fun fileObj(f: JObj?): TgFile? {
        f ?: return null
        val local = f.obj("local")
        return TgFile(f.int("id") ?: return null, f.long("size")?.takeIf { it > 0 } ?: f.long("expected_size") ?: 0L,
            local?.str("path")?.takeIf { it.isNotEmpty() }, local?.bool("is_downloading_completed") == true)
    }

    private fun biggestPhoto(photo: JObj?, type: String? = null): Pair<String, JObj>? {
        val sizes = photo?.list("sizes")?.mapNotNull { it.asObj() } ?: return null
        if (type != null) sizes.firstOrNull { it.str("type") == type }?.let { s -> s.obj("photo")?.let { return type to it } }
        val best = sizes.filter { it.str("type") !in setOf("i", "j") }
            .maxByOrNull { it.obj("photo")?.let { p -> p.long("size")?.takeIf { s -> s > 0 } ?: p.long("expected_size") } ?: 0L } ?: return null
        return (best.str("type") ?: "x") to (best.obj("photo") ?: return null)
    }

    /** The main file of a message (or the photo size named by [thumb]). */
    fun fileOfMessage(msg: JObj, thumb: String? = null): TgFile? {
        val c = msg.obj("content") ?: return null
        return when (c.str("@type")) {
            "messageDocument" -> fileObj(c.obj("document")?.obj("document"))
            "messagePhoto" -> fileObj(biggestPhoto(c.obj("photo"), thumb)?.second)
            "messageVideo" -> fileObj(c.obj("video")?.obj("video"))
            "messageAudio" -> fileObj(c.obj("audio")?.obj("audio"))
            "messageAnimation" -> fileObj(c.obj("animation")?.obj("animation"))
            "messageVoiceNote" -> fileObj(c.obj("voice_note")?.obj("voice"))
            "messageVideoNote" -> fileObj(c.obj("video_note")?.obj("video"))
            else -> null
        }
    }

    /** Small preview image of a message, if Telegram has one. */
    fun thumbnailOfMessage(msg: JObj): TgFile? {
        val c = msg.obj("content") ?: return null
        fun th(o: JObj?) = fileObj(o?.obj("thumbnail")?.obj("file"))
        return when (c.str("@type")) {
            "messageDocument" -> th(c.obj("document"))
            "messageVideo" -> th(c.obj("video"))
            "messageAudio" -> th(c.obj("audio"))
            "messagePhoto" -> {
                val sizes = c.obj("photo")?.list("sizes")?.mapNotNull { it.asObj() }
                fileObj(sizes?.firstOrNull { it.str("type") == "m" }?.obj("photo") ?: sizes?.firstOrNull()?.obj("photo"))
            }
            else -> null
        }
    }

    suspend fun getFile(fileId: Int): TgFile? = fileObj(call(td("getFile", "file_id" to fileId)))

    /**
     * Reads [count] bytes at [offset] of a Telegram file, downloading just that range when needed.
     * Used to stream files to other apps without downloading everything first.
     */
    suspend fun readRange(fileId: Int, offset: Long, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val lock = fileLocks.getOrPut(fileId) { Mutex() }
        return lock.withLock {
            val have = try {
                val r = call(td("getFileDownloadedPrefixSize", "file_id" to fileId, "offset" to offset))
                r.long("size") ?: r.long("count") ?: 0L
            } catch (_: TdError) { 0L }
            if (have < count) {
                val ahead = maxOf(count.toLong(), 4L * 1024 * 1024)
                call(td("downloadFile", "file_id" to fileId, "priority" to 32, "offset" to offset, "limit" to ahead, "synchronous" to true), timeoutMs = 10 * 60_000)
            }
            val part = call(td("readFilePart", "file_id" to fileId, "offset" to offset, "count" to count.toLong()))
            java.util.Base64.getDecoder().decode(part.str("data") ?: "")
        }
    }

    /** Downloads a whole file (resumes by itself if the connection drops). Returns the local path. */
    suspend fun downloadWhole(fileId: Int, priority: Int = 1, onProgress: ((Long) -> Unit)? = null): String {
        if (onProgress != null) fileListeners[fileId] = { f -> f.obj("local")?.long("downloaded_size")?.let(onProgress) }
        try {
            val f = call(td("downloadFile", "file_id" to fileId, "priority" to priority, "offset" to 0, "limit" to 0, "synchronous" to true), timeoutMs = Long.MAX_VALUE)
            val local = f.obj("local")
            if (local?.bool("is_downloading_completed") != true) throw TdError(500, "Download did not finish")
            return local.str("path")!!
        } finally { fileListeners.remove(fileId) }
    }

    suspend fun cancelDownload(fileId: Int) { try { call(td("cancelDownloadFile", "file_id" to fileId, "only_if_pending" to false)) } catch (_: Exception) {} }

    /** Frees the phone space TDLib used for a downloaded file (the file stays on Telegram). */
    suspend fun deleteLocal(fileId: Int) { try { call(td("deleteFile", "file_id" to fileId)) } catch (_: Exception) {} }

    /**
     * Uploads a local file as a document. Telegram uses the local file name as the document name.
     * Returns the server message id.
     */
    suspend fun uploadDocument(chatId: Long, file: File, caption: String, onProgress: ((Long) -> Unit)? = null): Long {
        ensureChat(chatId)
        val m = call(td("sendMessage",
            "chat_id" to chatId,
            "options" to td("messageSendOptions", "disable_notification" to true),
            // TDLib (Dec 2026): the file sits in an inputDocument object
            "input_message_content" to td("inputMessageDocument",
                "document" to td("inputDocument",
                    "document" to td("inputFileLocal", "path" to file.absolutePath),
                    "thumbnail" to null,
                    "disable_content_type_detection" to true),
                "caption" to td("formattedText", "text" to caption.take(1000), "entities" to emptyList<Any>())),
        ))
        val tempId = m.long("id")!!
        val key = "$chatId:$tempId"
        val fid = m.obj("content")?.obj("document")?.obj("document")?.int("id")
        if (fid != null && onProgress != null) fileListeners[fid] = { f -> f.obj("remote")?.long("uploaded_size")?.let(onProgress) }
        try {
            val done = sendDone.remove(key) ?: CompletableDeferred<JObj>().also { d ->
                sendWaiters[key] = d
                sendDone.remove(key)?.let { sendWaiters.remove(key); d.complete(it) }
            }.await()
            if (done.str("@type") == "error") throw TdError(done.int("code") ?: 0, done.str("message") ?: "Upload failed")
            return serverMsgId(done.long("id")!!)
        } finally { if (fid != null) fileListeners.remove(fid) }
    }

    suspend fun deleteMessages(chatId: Long, serverIds: List<Long>) {
        if (serverIds.isEmpty()) return
        ensureChat(chatId)
        for (chunk in serverIds.distinct().chunked(100))
            call(td("deleteMessages", "chat_id" to chatId, "message_ids" to chunk.map { tdMsgId(it) }, "revoke" to true))
    }

    suspend fun pin(chatId: Long, serverId: Long) {
        try { call(td("pinChatMessage", "chat_id" to chatId, "message_id" to tdMsgId(serverId), "disable_notification" to true, "only_for_self" to false)) } catch (_: Exception) {}
    }

    /** Newest index backup in the storage channel: (server message id, message). */
    suspend fun findLatestIndex(chatId: Long): Pair<Long, JObj>? {
        ensureChat(chatId)
        val r = call(td("searchChatMessages", "chat_id" to chatId, "query" to INDEX_FILE_NAME, "sender_id" to null,
            "from_message_id" to 0, "offset" to 0, "limit" to 30, "filter" to td("searchMessagesFilterDocument")))
        var best: JObj? = null
        for (x in r.list("messages") ?: emptyList<Any?>()) {
            val m = x.asObj() ?: continue
            val name = m.obj("content")?.obj("document")?.str("file_name")
            if (name != INDEX_FILE_NAME) continue
            if (best == null || (m.long("id") ?: 0) > (best.long("id") ?: 0)) best = m
        }
        return best?.let { serverMsgId(it.long("id")!!) to it }
    }

    // ---------- chats to sync ----------
    data class Conversation(val key: String, val title: String, val kind: String, val ref: JObj, val creator: Boolean, val private: Boolean)

    /** Saved Messages + your channels and groups (like listarConversas on the PC). */
    suspend fun listConversations(): List<Conversation> {
        val out = ArrayList<Conversation>()
        val (me, _) = me()
        out.add(Conversation("self", "Saved Messages", "salvas", jobj("type" to "self"), true, true))
        for (id in allChatIds()) {
            if (id == prefs.mainChatId || id == me) continue
            val chat = try { call(td("getChat", "chat_id" to id)) } catch (_: TdError) { continue }
            val type = chat.obj("type") ?: continue
            val title = chat.str("title")?.ifEmpty { null } ?: "No name"
            when (type.str("@type")) {
                "chatTypeSupergroup" -> {
                    val sg = type.long("supergroup_id") ?: continue
                    val (creator, isPublic) = try { isCreator(sg) } catch (_: TdError) { false to false }
                    out.add(Conversation("c$sg", title, if (type.bool("is_channel")) "canal" else "grupo",
                        jobj("type" to "channel", "id" to sg.toString()), creator, !isPublic))
                }
                "chatTypeBasicGroup" -> {
                    val g = type.long("basic_group_id") ?: continue
                    val creator = try { call(td("getBasicGroup", "basic_group_id" to g)).obj("status")?.str("@type") == "chatMemberStatusCreator" } catch (_: TdError) { false }
                    out.add(Conversation("g$g", title, "grupo", jobj("type" to "chat", "id" to g.toString()), creator, true))
                }
            }
        }
        return out
    }

    /** Photos, videos, files and music of a chat newer than [minServerId], newest first. */
    suspend fun scanMedia(ref: JObj, minServerId: Long, onMessage: suspend (JObj) -> Unit) {
        val chatId = chatIdOfRef(ref)
        ensureChat(chatId)
        val seen = HashSet<Long>()
        for (filter in listOf("searchMessagesFilterPhotoAndVideo", "searchMessagesFilterDocument", "searchMessagesFilterAudio")) {
            var from = 0L
            while (true) {
                val r = call(td("searchChatMessages", "chat_id" to chatId, "query" to "", "sender_id" to null,
                    "from_message_id" to from, "offset" to 0, "limit" to 100, "filter" to td(filter)))
                val msgs = r.list("messages")?.mapNotNull { it.asObj() } ?: emptyList()
                if (msgs.isEmpty()) break
                var stop = false
                for (m in msgs) {
                    val tid = m.long("id") ?: continue
                    if (serverMsgId(tid) <= minServerId) { stop = true; break }
                    if (seen.add(tid)) onMessage(m)
                }
                val next = r.long("next_from_message_id") ?: msgs.last().long("id") ?: 0L
                if (stop || next == 0L || next == from) break
                from = next
            }
        }
    }

    /** Name, size and type of a message's file; null for stickers, GIFs, voice and round videos. */
    fun mediaInfo(msg: JObj): MediaInfo? {
        val c = msg.obj("content") ?: return null
        val sid = serverMsgId(msg.long("id") ?: 0)
        val date = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.ROOT).format(Date((msg.long("date") ?: 0) * 1000))
        fun ext(mime: String?) = when (mime) {
            "video/mp4" -> ".mp4"; "video/quicktime" -> ".mov"; "video/x-matroska" -> ".mkv"; "video/webm" -> ".webm"
            "audio/mpeg" -> ".mp3"; "audio/ogg" -> ".ogg"; "audio/mp4" -> ".m4a"; "audio/x-flac", "audio/flac" -> ".flac"
            "image/jpeg" -> ".jpg"; "image/png" -> ".png"; "image/webp" -> ".webp"; "application/pdf" -> ".pdf"
            "application/zip" -> ".zip"; "application/vnd.android.package-archive" -> ".apk"; else -> ""
        }
        return when (c.str("@type")) {
            "messagePhoto" -> {
                val (type, p) = biggestPhoto(c.obj("photo")) ?: return null
                val size = p.long("size")?.takeIf { it > 0 } ?: p.long("expected_size") ?: 0L
                if (size == 0L) null else MediaInfo("foto_${date}_$sid.jpg", size, "image/jpeg", type)
            }
            "messageDocument" -> {
                val d = c.obj("document") ?: return null
                val f = fileObj(d.obj("document")) ?: return null
                val mime = d.str("mime_type") ?: ""
                MediaInfo(d.str("file_name")?.ifEmpty { null } ?: "arquivo_${date}_$sid${ext(mime)}", f.size, mime, null)
            }
            "messageVideo" -> {
                val v = c.obj("video") ?: return null
                val f = fileObj(v.obj("video")) ?: return null
                val mime = v.str("mime_type") ?: "video/mp4"
                MediaInfo(v.str("file_name")?.ifEmpty { null } ?: "video_${date}_$sid${ext(mime)}", f.size, mime, null)
            }
            "messageAudio" -> {
                val a = c.obj("audio") ?: return null
                val f = fileObj(a.obj("audio")) ?: return null
                val mime = a.str("mime_type") ?: "audio/mpeg"
                val named = listOfNotNull(a.str("performer")?.ifEmpty { null }, a.str("title")?.ifEmpty { null }).joinToString(" - ")
                MediaInfo(a.str("file_name")?.ifEmpty { null } ?: if (named.isNotEmpty()) named + ext(mime).ifEmpty { ".mp3" } else "audio_${date}_$sid${ext(mime)}", f.size, mime, null)
            }
            else -> null
        }
    }

    // ---------- phone storage used by Telegram files ----------
    suspend fun cacheBytes(): Long = try { call(td("getStorageStatisticsFast")).long("files_size") ?: 0 } catch (_: Exception) { 0 }

    /** Keeps Telegram's local cache under [maxBytes] (oldest files go first). size 0 = clear all. */
    suspend fun trimCache(maxBytes: Long, clearAll: Boolean = false) {
        try {
            call(td("optimizeStorage", "size" to maxBytes, "ttl" to (if (clearAll) 0 else -1), "count" to -1,
                "immunity_delay" to (if (clearAll) 0 else -1), "file_types" to emptyList<Any>(), "chat_ids" to emptyList<Any>(),
                "exclude_chat_ids" to emptyList<Any>(), "return_deleted_file_statistics" to false, "chat_limit" to 20), timeoutMs = 10 * 60_000)
        } catch (e: Exception) { Log.w(TAG, "optimizeStorage", e) }
    }
}
