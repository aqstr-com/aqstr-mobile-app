package com.aqstr.app.nostr

/** Minimal BIP-173 bech32 for NIP-19 npub keys */
object Bech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val GEN = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    private fun polymod(values: IntArray): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if ((top ushr i) and 1 == 1) chk = chk xor GEN[i]
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray =
        IntArray(hrp.length * 2 + 1).also { out ->
            hrp.forEachIndexed { i, c ->
                out[i] = c.code ushr 5
                out[i + hrp.length + 1] = c.code and 31
            }
        }

    private fun convertBits(data: ByteArray, from: Int, to: Int, pad: Boolean): ByteArray {
        var acc = 0
        var bits = 0
        val out = ArrayList<Byte>()
        val maxv = (1 shl to) - 1
        for (b in data) {
            val value = b.toInt() and 0xff
            require(value ushr from == 0) { "Invalid data" }
            acc = (acc shl from) or value
            bits += from
            while (bits >= to) {
                bits -= to
                out.add(((acc ushr bits) and maxv).toByte())
            }
        }
        if (pad) {
            if (bits > 0) out.add(((acc shl (to - bits)) and maxv).toByte())
        } else {
            require(bits < from && ((acc shl (to - bits)) and maxv) == 0) { "Invalid padding" }
        }
        return out.toByteArray()
    }

    fun encode(hrp: String, data: ByteArray): String {
        val values = convertBits(data, 8, 5, true).map { it.toInt() }.toIntArray()
        val mod = polymod(hrpExpand(hrp) + values + IntArray(6)) xor 1
        val checksum = IntArray(6) { (mod ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (values + checksum).joinToString("") { CHARSET[it].toString() }
    }

    /** Returns (hrp, data bytes) */
    fun decode(input: String): Pair<String, ByteArray> {
        val s = input.trim()
        require(s == s.lowercase() || s == s.uppercase()) { "Mixed case" }
        val lower = s.lowercase()
        val sep = lower.lastIndexOf('1')
        require(sep >= 1 && sep + 7 <= lower.length) { "Invalid bech32" }
        val hrp = lower.substring(0, sep)
        val values = lower.substring(sep + 1).map { c ->
            CHARSET.indexOf(c).also { require(it >= 0) { "Invalid character" } }
        }.toIntArray()
        require(polymod(hrpExpand(hrp) + values) == 1) { "Bad checksum" }
        val data = values.copyOfRange(0, values.size - 6).map { it.toByte() }.toByteArray()
        return hrp to convertBits(data, 5, 8, false)
    }
}

object Nip19 {
    fun npub(pubkeyHex: String) = Bech32.encode("npub", Hex.decode(pubkeyHex))

    /** Accepts npub1… or 64-char hex; returns lowercase hex */
    fun parsePublicKey(input: String): String {
        val s = input.trim()
        if (Hex.isHex64(s)) return s.lowercase()
        val (hrp, data) = Bech32.decode(s)
        require(hrp == "npub" && data.size == 32) { "Not an npub key" }
        return Hex.encode(data)
    }
}
