package com.anand.pbstorage.core

/**
 * Small JSON library with the same output as JavaScript's JSON.stringify.
 * Objects keep key order (LinkedHashMap) so data written by the PC app round-trips unchanged.
 *   object  -> JObj (LinkedHashMap<String, Any?>)
 *   array   -> MutableList<Any?>
 *   number  -> Long (integers) or Double
 *   string, Boolean, null
 */
typealias JObj = LinkedHashMap<String, Any?>

object Json {
    fun parse(text: String): Any? = Parser(text).run { val v = value(); ws(); if (i != s.length) err("trailing data"); v }

    fun obj(text: String): JObj = parse(text) as? JObj ?: throw IllegalArgumentException("JSON is not an object")

    fun stringify(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> str(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> num(sb, v)
            is Float -> num(sb, v.toDouble())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (x === Undefined) continue
                    if (!first) sb.append(',')
                    first = false
                    str(sb, k.toString()); sb.append(':'); write(sb, x)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) { if (!first) sb.append(','); first = false; write(sb, x) }
                sb.append(']')
            }
            is Array<*> -> write(sb, v.toList())
            else -> str(sb, v.toString())
        }
    }

    private fun num(sb: StringBuilder, d: Double) {
        if (d.isNaN() || d.isInfinite()) { sb.append("null"); return }
        val a = Math.abs(d)
        when {
            d == Math.floor(d) && a < 1e15 -> sb.append(d.toLong().toString())
            a >= 1e21 || (a < 1e-6 && a != 0.0) -> {
                // JavaScript style: 1e+21, 1.5e-7
                val t = d.toString().replace("E", "e")
                val (m, e) = t.split("e").let { it[0] to it[1] }
                sb.append(m.removeSuffix(".0")).append('e').append(if (e.startsWith("-")) e else "+$e")
            }
            else -> sb.append(java.math.BigDecimal(d.toString()).stripTrailingZeros().toPlainString())
        }
    }

    private fun str(sb: StringBuilder, s: String) {
        sb.append('"')
        for ((idx, c) in s.withIndex()) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ' || (c in '\uD800'..'\uDFFF' && !isPaired(s, idx))) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    // Lone surrogates are escaped by JSON.stringify; paired ones are written as-is.
    private fun isPaired(s: String, i: Int): Boolean {
        val c = s[i]
        return if (Character.isHighSurrogate(c)) i + 1 < s.length && Character.isLowSurrogate(s[i + 1])
        else i > 0 && Character.isHighSurrogate(s[i - 1])
    }

    /** Marker to drop a key when stringifying (like `undefined` in JS). */
    object Undefined

    private class Parser(val s: String) {
        var i = 0
        fun err(m: String): Nothing = throw IllegalArgumentException("JSON: $m at $i")
        fun ws() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) err("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else err("unexpected '$c'")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) err("bad literal"); i += w.length; return v }
        fun obj(): JObj {
            val m = JObj(); i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); if (i >= s.length || s[i] != '"') err("expected key")
                val k = string(); ws()
                if (i >= s.length || s[i] != ':') err("expected ':'")
                i++
                m[k] = value(); ws()
                if (i >= s.length) err("unexpected end")
                when (s[i]) { ',' -> i++; '}' -> { i++; return m }; else -> err("expected ',' or '}'") }
            }
        }
        fun arr(): MutableList<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                if (i >= s.length) err("unexpected end")
                when (s[i]) { ',' -> i++; ']' -> { i++; return l }; else -> err("expected ',' or ']'") }
            }
        }
        fun string(): String {
            val sb = StringBuilder(); i++
            while (true) {
                if (i >= s.length) err("unterminated string")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) err("bad escape")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> { if (i + 4 > s.length) err("bad unicode"); sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> err("bad escape '$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun number(): Any {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && s[i] in '0'..'9') i++
            var frac = false
            if (i < s.length && s[i] == '.') { frac = true; i++; while (i < s.length && s[i] in '0'..'9') i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) { frac = true; i++; if (i < s.length && (s[i] == '+' || s[i] == '-')) i++; while (i < s.length && s[i] in '0'..'9') i++ }
            val t = s.substring(st, i)
            if (!frac) t.toLongOrNull()?.let { return it }
            val d = t.toDouble()
            return if (d == Math.floor(d) && Math.abs(d) < 9.0e15) d.toLong() else d
        }
    }
}

// ---------- small typed accessors ----------
fun Any?.asObj(): JObj? = this as? JObj
fun Any?.asList(): MutableList<Any?>? = @Suppress("UNCHECKED_CAST") (this as? MutableList<Any?>)
fun JObj.str(k: String): String? = this[k] as? String
fun JObj.long(k: String): Long? = when (val v = this[k]) { is Long -> v; is Int -> v.toLong(); is Double -> v.toLong(); is String -> v.toLongOrNull(); else -> null }
fun JObj.int(k: String): Int? = long(k)?.toInt()
fun JObj.bool(k: String): Boolean = when (val v = this[k]) { is Boolean -> v; null -> false; is Long -> v != 0L; is String -> v.isNotEmpty(); else -> true }
fun JObj.obj(k: String): JObj? = this[k] as? JObj
fun JObj.list(k: String): MutableList<Any?>? = this[k].asList()
fun jobj(vararg pairs: Pair<String, Any?>): JObj = JObj().apply { for ((k, v) in pairs) put(k, v) }

/** Deep copy (like JSON.parse(JSON.stringify(x))). */
fun deepCopy(v: Any?): Any? = when (v) {
    is Map<*, *> -> JObj().also { m -> for ((k, x) in v) m[k.toString()] = deepCopy(x) }
    is List<*> -> ArrayList<Any?>().also { l -> for (x in v) l.add(deepCopy(x)) }
    else -> v
}
