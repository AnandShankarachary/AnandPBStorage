package com.anand.pbstorage.core

/** Path helpers, identical in behaviour to the PC app (index-store.js / sync.js). */
object Paths {
    const val TELEGRAM_ROOT = "/Telegram"

    fun norm(p: String?): String {
        val parts = ArrayList<String>()
        for (seg in (p ?: "/").replace('\\', '/').split('/')) {
            if (seg.isEmpty() || seg == ".") continue
            if (seg == "..") { if (parts.isNotEmpty()) parts.removeAt(parts.size - 1) } else parts.add(seg)
        }
        return "/" + parts.joinToString("/")
    }

    /** Case-insensitive key (the PC drive is a Windows drive). Matches JS toLowerCase for common text. */
    fun keyOf(p: String?): String = norm(p).lowercase(java.util.Locale.ROOT)

    fun parentOf(p: String): String { val n = norm(p); val i = n.lastIndexOf('/'); return if (i <= 0) "/" else n.substring(0, i) }

    fun baseOf(p: String): String { val n = norm(p); return n.substring(n.lastIndexOf('/') + 1) }

    fun join(dir: String, name: String): String = norm("$dir/$name")

    fun extOf(name: String): String { val b = name.substringAfterLast('/'); val i = b.lastIndexOf('.'); return if (i <= 0) "" else b.substring(i) }

    private val BAD = Regex("[<>:\"/\\\\|?*\\u0000-\\u001f]")
    private val RESERVED = Regex("^(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?$", RegexOption.IGNORE_CASE)

    /** A file name that is valid on Windows too (so the PC drive can show it). */
    fun safeName(s: String?, fallback: String = "sem nome"): String {
        var n = (s ?: "").replace(BAD, "_").replace(Regex("\\s+"), " ").trim().replace(Regex("[. ]+$"), "")
        if (RESERVED.matches(n)) n = "_$n"
        if (n.isEmpty()) n = fallback
        if (n.length > 150) { val ext = extOf(n).take(12); n = n.substring(0, 150 - ext.length) + ext }
        return n
    }

    private val CATEGORIES = listOf(
        "Fotos" to Regex("^(jpe?g|png|gif|webp|bmp|heic|heif|tiff?|svg|ico|raw|cr2|nef|dng|psd)$"),
        "Vídeos" to Regex("^(mp4|mkv|avi|mov|wmv|flv|webm|m4v|3gp|ts|mts|m2ts|mpe?g|vob)$"),
        "Músicas" to Regex("^(mp3|wav|flac|aac|ogg|oga|opus|m4a|wma|aiff?|mid|midi)$"),
        "Documentos" to Regex("^(pdf|docx?|xlsx?|xlsm|pptx?|txt|rtf|odt|ods|odp|csv|epub|mobi|azw3?|md|json|xml|html?|srt|ass)$"),
        "Programas" to Regex("^(exe|msi|msix|appx|apk|apks|xapk|apkm|aab|dmg|pkg|deb|rpm|appimage|bat|cmd|ps1|jar|sh|reg)$"),
        "Compactados" to Regex("^(zip|rar|7z|tar|gz|tgz|bz2|xz|zst|iso|img|cab)$"),
    )

    /** Same folder names the PC uses for synced chats (kept in Portuguese so both apps agree). */
    fun category(name: String?, mime: String?): String {
        val ext = extOf(name ?: "").removePrefix(".").lowercase(java.util.Locale.ROOT)
        for ((cat, re) in CATEGORIES) if (re.matches(ext)) return cat
        val m = mime ?: ""
        return when {
            m.startsWith("image/") -> "Fotos"
            m.startsWith("video/") -> "Vídeos"
            m.startsWith("audio/") -> "Músicas"
            Regex("pdf|msword|officedocument|text/").containsMatchIn(m) -> "Documentos"
            Regex("android\\.package|msdownload|x-msi").containsMatchIn(m) -> "Programas"
            Regex("zip|rar|7z|compressed|tar").containsMatchIn(m) -> "Compactados"
            else -> "Outros"
        }
    }

    private val MIME = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        "heic" to "image/heic", "bmp" to "image/bmp", "svg" to "image/svg+xml",
        "mp4" to "video/mp4", "mkv" to "video/x-matroska", "mov" to "video/quicktime", "webm" to "video/webm", "3gp" to "video/3gpp", "avi" to "video/x-msvideo",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "ogg" to "audio/ogg", "opus" to "audio/ogg", "flac" to "audio/flac", "wav" to "audio/wav",
        "pdf" to "application/pdf", "txt" to "text/plain", "csv" to "text/csv", "json" to "application/json", "xml" to "text/xml", "html" to "text/html", "htm" to "text/html",
        "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed", "apk" to "application/vnd.android.package-archive",
        "epub" to "application/epub+zip",
    )

    fun mimeOf(name: String): String = MIME[extOf(name).removePrefix(".").lowercase(java.util.Locale.ROOT)] ?: "application/octet-stream"
}
