package com.aqstr.app.nostr

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A Nostr event (NIP-01). `id`/`sig` are empty until signed. */
data class NostrEvent(
    val pubkey: String,
    val createdAt: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val id: String = "",
    val sig: String = "",
) {
    /** The canonical serialization whose SHA-256 is the event id */
    fun serializeForId(): String = buildString {
        append("[0,")
        appendJsonString(pubkey)
        append(',').append(createdAt)
        append(',').append(kind)
        append(",[")
        tags.forEachIndexed { i, tag ->
            if (i > 0) append(',')
            append('[')
            tag.forEachIndexed { j, v ->
                if (j > 0) append(',')
                appendJsonString(v)
            }
            append(']')
        }
        append("],")
        appendJsonString(content)
        append(']')
    }

    fun computeId(): String = Hex.encode(MessageDigest.getInstance("SHA-256").digest(serializeForId().toByteArray(Charsets.UTF_8)))

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("pubkey", pubkey)
        put("created_at", createdAt)
        put("kind", kind)
        put("tags", JSONArray().apply { tags.forEach { t -> put(JSONArray(t)) } })
        put("content", content)
        put("sig", sig)
    }

    companion object {
        /** Parses an event template from the page; `pubkey`/`id`/`sig` in it are ignored unless [keepSigned] */
        fun fromJson(o: JSONObject, pubkey: String? = null, keepSigned: Boolean = false): NostrEvent {
            val tagsJson = o.optJSONArray("tags") ?: JSONArray()
            val tags = (0 until tagsJson.length()).map { i ->
                val t = tagsJson.getJSONArray(i)
                (0 until t.length()).map { j -> t.get(j).let { v -> if (v == JSONObject.NULL) "" else v.toString() } }
            }
            val kind = o.getInt("kind")
            require(kind in 0..65535) { "Invalid kind" }
            return NostrEvent(
                pubkey = pubkey ?: o.optString("pubkey"),
                createdAt = if (o.has("created_at")) o.getLong("created_at") else System.currentTimeMillis() / 1000,
                kind = kind,
                tags = tags,
                content = o.optString("content", ""),
                id = if (keepSigned) o.optString("id") else "",
                sig = if (keepSigned) o.optString("sig") else "",
            )
        }

        /**
         * Same escaping as JSON.stringify, which nostr-tools (and so the AQSTR server) uses for ids:
         * short escapes for quote, backslash, \b \f \n \r \t; \u00XX for other control characters.
         */
        private fun StringBuilder.appendJsonString(s: String) {
            append('"')
            for (c in s) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
            }
            append('"')
        }
    }
}
