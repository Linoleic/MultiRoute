package com.multiroute.hotspot

/**
 * Pure-Kotlin ISO/IEC 18004 QR code encoder (Byte mode, ECC Level M, Versions 1–10)
 * and Wi-Fi SoftAP payload formatter (`WIFI:T:...;S:...;P:...;H:...;;`).
 */
internal object WifiQrEncoder {

    class QrMatrix(
        val size: Int,
        val version: Int,
        val modules: BooleanArray
    ) {
        operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private data class VersionSpec(
        val version: Int,
        val totalCodewords: Int,
        val ecPerBlock: Int,
        val g1Blocks: Int,
        val g1DataCw: Int,
        val g2Blocks: Int,
        val g2DataCw: Int,
        val alignments: IntArray
    ) {
        val totalDataCodewords: Int get() = g1Blocks * g1DataCw + g2Blocks * g2DataCw
    }

    // Standard ISO/IEC 18004 ECC Level M parameters for Versions 1..10.
    private val VERSION_SPECS = arrayOf(
        VersionSpec(1, 26, 10, 1, 16, 0, 0, intArrayOf()),
        VersionSpec(2, 44, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
        VersionSpec(3, 70, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
        VersionSpec(4, 100, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
        VersionSpec(5, 134, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
        VersionSpec(6, 172, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
        VersionSpec(7, 196, 18, 4, 31, 0, 0, intArrayOf(6, 22, 38)),
        VersionSpec(8, 242, 22, 2, 38, 2, 39, intArrayOf(6, 24, 42)),
        VersionSpec(9, 292, 22, 3, 36, 2, 37, intArrayOf(6, 26, 46)),
        VersionSpec(10, 346, 26, 4, 43, 1, 44, intArrayOf(6, 28, 50))
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    fun buildWifiPayload(config: SoftApConfig): String {
        val type = when (config.securityType) {
            SoftApConfig.SECURITY_OPEN -> "nopass"
            SoftApConfig.SECURITY_WPA3_SAE -> "SAE"
            else -> "WPA"
        }
        val escapedSsid = escapeWifiField(config.ssid)
        val escapedPass = escapeWifiField(config.passphrase)
        return buildString {
            append("WIFI:T:").append(type).append(';')
            append("S:").append(escapedSsid).append(';')
            if (type != "nopass") {
                append("P:").append(escapedPass).append(';')
            }
            append("H:").append(config.hiddenSsid).append(";;")
        }
    }

    private fun escapeWifiField(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\', ';', ',', '"', ':' -> append('\\').append(ch)
                else -> append(ch)
            }
        }
    }

    fun encodeQr(text: String): QrMatrix {
        val dataBytes = text.toByteArray(Charsets.UTF_8)
        val spec = selectVersion(dataBytes.size)
        val dataCodewords = encodeDataCodewords(dataBytes, spec)
        val finalStream = buildFinalBitStream(dataCodewords, spec)

        val size = spec.version * 4 + 17
        val baseModules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        drawFunctionPatterns(spec, size, baseModules, isFunction)

        placeDataBits(finalStream, size, baseModules, isFunction)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = baseModules

        for (mask in 0 until 8) {
            val candidate = baseModules.copyOf()
            applyMask(mask, size, candidate, isFunction)
            writeFormatInfo(mask, size, candidate)
            if (spec.version >= 7) {
                writeVersionInfo(spec.version, size, candidate)
            }
            val penalty = computePenalty(candidate, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }
        // Keep bestMask used to avoid unused-var warning while preserving clarity.
        if (bestMask < 0) error("Unreachable")
        return QrMatrix(size = size, version = spec.version, modules = bestModules)
    }

    private fun selectVersion(byteLen: Int): VersionSpec {
        for (spec in VERSION_SPECS) {
            val charCountBits = if (spec.version <= 9) 8 else 16
            val neededBits = 4 + charCountBits + byteLen * 8
            if (neededBits <= spec.totalDataCodewords * 8) {
                return spec
            }
        }
        throw IllegalArgumentException("Payload too long for QR v1-v10 ECC-M ($byteLen bytes)")
    }

    private fun encodeDataCodewords(dataBytes: ByteArray, spec: VersionSpec): IntArray {
        val bits = ArrayList<Int>(spec.totalDataCodewords * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }
        appendBits(0b0100, 4) // Byte mode indicator
        val charCountBits = if (spec.version <= 9) 8 else 16
        appendBits(dataBytes.size, charCountBits)
        for (b in dataBytes) {
            appendBits(b.toInt() and 0xFF, 8)
        }
        val capacityBits = spec.totalDataCodewords * 8
        val terminator = minOf(4, capacityBits - bits.size)
        repeat(terminator) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val out = IntArray(spec.totalDataCodewords)
        var cwIdx = 0
        var bitIdx = 0
        while (bitIdx < bits.size) {
            var v = 0
            for (j in 0 until 8) {
                v = (v shl 1) or bits[bitIdx++]
            }
            out[cwIdx++] = v
        }
        var padToggle = true
        while (cwIdx < out.size) {
            out[cwIdx++] = if (padToggle) 0xEC else 0x11
            padToggle = !padToggle
        }
        return out
    }

    private fun buildFinalBitStream(dataCodewords: IntArray, spec: VersionSpec): BooleanArray {
        val totalBlocks = spec.g1Blocks + spec.g2Blocks
        val blocks = ArrayList<IntArray>(totalBlocks)
        val ecBlocks = ArrayList<IntArray>(totalBlocks)
        val genPoly = reedSolomonGenerator(spec.ecPerBlock)

        var offset = 0
        repeat(spec.g1Blocks) {
            val block = dataCodewords.copyOfRange(offset, offset + spec.g1DataCw)
            offset += spec.g1DataCw
            blocks.add(block)
            ecBlocks.add(reedSolomonRemainder(block, genPoly, spec.ecPerBlock))
        }
        repeat(spec.g2Blocks) {
            val block = dataCodewords.copyOfRange(offset, offset + spec.g2DataCw)
            offset += spec.g2DataCw
            blocks.add(block)
            ecBlocks.add(reedSolomonRemainder(block, genPoly, spec.ecPerBlock))
        }

        val interleaved = ArrayList<Int>(spec.totalCodewords)
        val maxDataLen = maxOf(spec.g1DataCw, if (spec.g2Blocks > 0) spec.g2DataCw else 0)
        for (i in 0 until maxDataLen) {
            for (b in blocks) {
                if (i < b.size) interleaved.add(b[i])
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) {
                interleaved.add(ec[i])
            }
        }

        val remainderBits = when (spec.version) {
            1 -> 0
            in 2..6 -> 7
            else -> 0
        }
        val stream = BooleanArray(interleaved.size * 8 + remainderBits)
        var idx = 0
        for (cw in interleaved) {
            for (bit in 7 downTo 0) {
                stream[idx++] = ((cw ushr bit) and 1) != 0
            }
        }
        return stream
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun reedSolomonGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun reedSolomonRemainder(data: IntArray, generator: IntArray, ecLen: Int): IntArray {
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) {
                    rem[j] = rem[j] xor gfMul(generator[j + 1], factor)
                }
            }
        }
        return rem
    }

    private fun drawFunctionPatterns(
        spec: VersionSpec,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray
    ) {
        fun setFn(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                val idx = y * size + x
                modules[idx] = dark
                isFunction[idx] = true
            }
        }

        fun drawFinder(ox: Int, oy: Int) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val x = ox + dx
                    val y = oy + dy
                    if (x !in 0 until size || y !in 0 until size) continue
                    val dist = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                    val dark = dist != 2 && dist != 4
                    setFn(x, y, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(size - 7, 0)
        drawFinder(0, size - 7)

        val align = spec.alignments
        for (ay in align) {
            for (ax in align) {
                if ((ax == 6 && ay == 6) ||
                    (ax == 6 && ay == size - 7) ||
                    (ax == size - 7 && ay == 6)
                ) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFn(ax + dx, ay + dy, dist != 1)
                    }
                }
            }
        }

        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            setFn(i, 6, dark)
            setFn(6, i, dark)
        }

        setFn(8, 4 * spec.version + 9, true)

        // Reserve format information areas
        for (i in 0..8) {
            if (i != 6) {
                setFn(8, i, false)
                setFn(i, 8, false)
            }
        }
        for (i in 0 until 8) {
            setFn(size - 1 - i, 8, false)
            if (i < 7) setFn(8, size - 1 - i, false)
        }

        // Reserve version information areas for v >= 7
        if (spec.version >= 7) {
            for (i in 0 until 6) {
                for (j in 0 until 3) {
                    setFn(size - 11 + j, i, false)
                    setFn(i, size - 11 + j, false)
                }
            }
        }
    }

    private fun placeDataBits(
        stream: BooleanArray,
        size: Int,
        modules: BooleanArray,
        isFunction: BooleanArray
    ) {
        var bitIdx = 0
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                val y = if (upward) size - 1 - vert else vert
                for (dx in 0 until 2) {
                    val x = right - dx
                    val idx = y * size + x
                    if (!isFunction[idx]) {
                        modules[idx] = if (bitIdx < stream.size) stream[bitIdx++] else false
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(mask: Int, size: Int, modules: BooleanArray, isFunction: BooleanArray) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunction[idx]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (y / 2 + x / 3) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    else -> false
                }
                if (invert) modules[idx] = !modules[idx]
            }
        }
    }

    internal fun computeFormatBits(mask: Int): Int {
        // ECC Level M = 0b00
        val data = (0b00 shl 3) or (mask and 0x7)
        var rem = data shl 10
        val poly = 0x537
        for (bit in 14 downTo 10) {
            if (((rem ushr bit) and 1) != 0) {
                rem = rem xor (poly shl (bit - 10))
            }
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    private fun writeFormatInfo(mask: Int, size: Int, modules: BooleanArray) {
        val bits = computeFormatBits(mask)
        for (i in 0 until 15) {
            val dark = ((bits ushr i) and 1) != 0
            // Copy 1: top-left
            when {
                i < 6 -> modules[i * size + 8] = dark
                i < 8 -> modules[(i + 1) * size + 8] = dark
                else -> modules[(size - 15 + i) * size + 8] = dark
            }
            // Copy 2: top-right & bottom-left
            when {
                i < 8 -> modules[8 * size + (size - 1 - i)] = dark
                i < 9 -> modules[8 * size + (15 - i)] = dark
                else -> modules[8 * size + (14 - i)] = dark
            }
        }
    }

    internal fun computeVersionBits(version: Int): Int {
        var rem = version shl 12
        val poly = 0x1F25
        for (bit in 17 downTo 12) {
            if (((rem ushr bit) and 1) != 0) {
                rem = rem xor (poly shl (bit - 12))
            }
        }
        return (version shl 12) or rem
    }

    private fun writeVersionInfo(version: Int, size: Int, modules: BooleanArray) {
        val bits = computeVersionBits(version)
        for (i in 0 until 18) {
            val dark = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            modules[b * size + a] = dark
            modules[a * size + b] = dark
        }
    }

    private fun computePenalty(modules: BooleanArray, size: Int): Int {
        var penalty = 0
        // N1: 5+ consecutive same-color modules in rows/cols
        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // N2: 2x2 same-color blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (modules[y * size + x + 1] == c &&
                    modules[(y + 1) * size + x] == c &&
                    modules[(y + 1) * size + x + 1] == c
                ) {
                    penalty += 3
                }
            }
        }

        // N3: finder-like patterns in rows/cols
        val pat1 = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
        val pat2 = booleanArrayOf(false, false, false, false, true, false, true, true, true, false, true)
        for (y in 0 until size) {
            for (x in 0..size - 11) {
                var m1 = true
                var m2 = true
                for (k in 0 until 11) {
                    val v = modules[y * size + x + k]
                    if (v != pat1[k]) m1 = false
                    if (v != pat2[k]) m2 = false
                    if (!m1 && !m2) break
                }
                if (m1) penalty += 40
                if (m2) penalty += 40
            }
        }
        for (x in 0 until size) {
            for (y in 0..size - 11) {
                var m1 = true
                var m2 = true
                for (k in 0 until 11) {
                    val v = modules[(y + k) * size + x]
                    if (v != pat1[k]) m1 = false
                    if (v != pat2[k]) m2 = false
                    if (!m1 && !m2) break
                }
                if (m1) penalty += 40
                if (m2) penalty += 40
            }
        }

        // N4: dark module ratio deviation from 50%
        var darkCount = 0
        for (m in modules) if (m) darkCount++
        val total = modules.size
        val k = kotlin.math.abs(darkCount * 20 - total * 10) / total
        penalty += k * 10
        return penalty
    }
}
