package social.onlyboosts.app.nostr

/** npub encoding (NIP-19). The app shows npubs, never hex. */
object Bech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun npubFromHex(hex: String): String = encode("npub", hex.hexToBytes())

    fun hexFromNpub(npub: String): String? = try {
        val (hrp, data) = decode(npub.trim().lowercase())
        if (hrp != "npub" || data.size != 32) null else data.toHex()
    } catch (e: Exception) {
        null
    }

    /** The 32 bytes of an nsec, or null. Never logged; the caller holds the only copy. */
    fun secretFromNsec(nsec: String): ByteArray? = try {
        val (hrp, data) = decode(nsec.trim().lowercase())
        if (hrp != "nsec" || data.size != 32) null else data
    } catch (e: Exception) {
        null
    }

    private fun polymod(values: IntArray): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (v in values) {
            val b = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if (((b ushr i) and 1) == 1) chk = chk xor gen[i]
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray =
        (hrp.map { it.code ushr 5 } + 0 + hrp.map { it.code and 31 }).toIntArray()

    private fun convertBits(data: ByteArray, from: Int, to: Int, pad: Boolean): IntArray {
        var acc = 0; var bits = 0
        val out = ArrayList<Int>()
        val maxv = (1 shl to) - 1
        for (b in data) {
            acc = (acc shl from) or (b.toInt() and 0xff)
            bits += from
            while (bits >= to) { bits -= to; out.add((acc ushr bits) and maxv) }
        }
        if (pad && bits > 0) out.add((acc shl (to - bits)) and maxv)
        else require(pad || (bits < from && ((acc shl (to - bits)) and maxv) == 0))
        return out.toIntArray()
    }

    private fun encode(hrp: String, data: ByteArray): String {
        val values = convertBits(data, 8, 5, true)
        val pm = polymod(hrpExpand(hrp) + values + IntArray(6)) xor 1
        val checksum = IntArray(6) { (pm ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (values + checksum).joinToString("") { CHARSET[it].toString() }
    }

    private fun decode(s: String): Pair<String, ByteArray> {
        val pos = s.lastIndexOf('1')
        val hrp = s.substring(0, pos)
        val values = s.substring(pos + 1).map { CHARSET.indexOf(it).also { v -> require(v >= 0) } }.toIntArray()
        require(polymod(hrpExpand(hrp) + values) == 1)
        val data = values.copyOfRange(0, values.size - 6)
        var acc = 0; var bits = 0
        val out = ArrayList<Byte>()
        for (v in data) {
            acc = (acc shl 5) or v; bits += 5
            while (bits >= 8) { bits -= 8; out.add(((acc ushr bits) and 0xff).toByte()) }
        }
        return hrp to out.toByteArray()
    }
}
