package com.example.npucourse.domain.importer

/**
 * Minimal BIFF8 (.xls, Excel 97-2003) reader for timetable exports.
 *
 * Like the in-house xlsx reader this deliberately decodes only what a schedule grid needs —
 * the OLE2 container, the Workbook stream, text/number cells, merged ranges and the shared
 * string table — instead of bundling Apache POI into the Android app. Every other record is
 * skipped, and all resource limits match [SpreadsheetTimetableParser].
 */
internal object XlsWorkbookReader {

    data class XlsSheet(val rows: List<List<String>>, val merges: List<XlsMerge>)
    data class XlsMerge(val firstRow: Int, val firstCol: Int, val lastRow: Int, val lastCol: Int)
    data class XlsWorkbook(val sheets: List<XlsSheet>, val dateSystem1904: Boolean)

    private const val END_OF_CHAIN = 0xFFFFFFFE.toInt()
    private const val FREE_SECTOR = 0xFFFFFFFF.toInt()
    private const val MAX_SST_STRINGS = 200_000
    internal const val MAX_SHEETS = 256
    private const val RECORD_BOF = 0x0809
    private const val RECORD_EOF = 0x000A
    private const val RECORD_CONTINUE = 0x003C
    private const val RECORD_SST = 0x00FC
    private const val RECORD_LABELSST = 0x00FD
    private const val RECORD_LABEL = 0x0204
    private const val RECORD_RSTRING = 0x00D6
    private const val RECORD_NUMBER = 0x0203
    private const val RECORD_RK = 0x027E
    private const val RECORD_MULRK = 0x00BD
    private const val RECORD_FORMULA = 0x0006
    private const val RECORD_STRING = 0x0207
    private const val RECORD_MERGEDCELLS = 0x00E5
    private const val RECORD_BOUNDSHEET = 0x0085
    private const val RECORD_FILEPASS = 0x02BF
    private const val RECORD_DATE_MODE = 0x0022

    fun read(bytes: ByteArray): List<XlsSheet> = readWorkbook(bytes).sheets

    fun readWorkbook(bytes: ByteArray): XlsWorkbook {
        val container = Ole2Container(bytes)
        val stream = container.stream("WORKBOOK") ?: container.stream("BOOK")
            ?: if (container.hasStream("ENCRYPTEDPACKAGE")) {
                throw SpreadsheetFormatException("该文件已加密，请先解除密码保护后再导入")
            } else {
                throw SpreadsheetFormatException("不是有效的 Excel 97-2003 文件（缺少工作簿数据）")
            }
        return parseWorkbookStream(stream)
    }

    // ---------------------------------------------------------------- OLE2 container

    private class Ole2Container(private val data: ByteArray) {
        private val sectorSize: Int
        private val miniSectorSize = 64
        private val miniCutoff: Int
        private val fat: IntArray
        private val miniFat: IntArray
        private val miniStream: ByteArray
        private val entries: List<Entry>

        class Entry(val name: String, val isStream: Boolean, val startSector: Int, val size: Long)

        init {
            if (data.size < 512) throw SpreadsheetFormatException("不是有效的 .xls 文件（文件头不完整）")
            for (i in 0 until 8) {
                if (data[i] != OLE2_SIGNATURE[i]) throw SpreadsheetFormatException("不是有效的 .xls 文件")
            }
            val sectorShift = readU16(data, 30)
            if (sectorShift !in 6..20) throw SpreadsheetFormatException("不是有效的 .xls 文件（扇区大小异常）")
            sectorSize = 1 shl sectorShift
            miniCutoff = readU32(data, 56)
            // MS-CFB header: FirstMiniFAT@60, NumMiniFAT@64, FirstDIFAT@68, NumDIFAT@72, DIFAT[109]@76
            val firstDirSector = readU32(data, 48)
            val firstMiniFatSector = readU32(data, 60)
            val miniFatSectorCount = readU32(data, 64)
            val firstDifatSector = readU32(data, 68)
            val difatSectorCount = readU32(data, 72)

            fat = buildFat(firstDifatSector, difatSectorCount)
            entries = readDirectory(firstDirSector)
            val root = entries.firstOrNull { !it.isStream }
                ?: throw SpreadsheetFormatException("不是有效的 .xls 文件（缺少根目录）")
            val miniFatBytes = readSectorChain(firstMiniFatSector, miniFatSectorCount.toLong() * sectorSize)
            miniFat = IntArray(miniFatBytes.size / 4) { readU32(miniFatBytes, 4 * it) }
            miniStream = if (root.size > 0) readSectorChain(root.startSector, root.size) else ByteArray(0)
        }

        fun hasStream(name: String): Boolean = entries.any { it.isStream && it.name.uppercase() == name }

        fun stream(name: String): ByteArray? {
            val entry = entries.firstOrNull { it.isStream && it.name.uppercase() == name } ?: return null
            return if (entry.size >= miniCutoff) readSectorChain(entry.startSector, entry.size)
            else readMiniChain(entry.startSector, entry.size)
        }

        private fun readSectorChain(start: Int, size: Long): ByteArray {
            val output = java.io.ByteArrayOutputStream(size.coerceAtMost(16L * 1024 * 1024).toInt())
            appendChain(start, size, output)
            return output.toByteArray()
        }

        private fun readMiniChain(start: Int, size: Long): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            appendMiniChain(start, size, output)
            return output.toByteArray()
        }

        private fun appendChain(start: Int, size: Long, output: java.io.ByteArrayOutputStream) {
            if (size <= 0) return
            var sector = start
            var remaining = size
            var guard = 0
            while (sector != END_OF_CHAIN) {
                if (guard++ > fat.size + 1 || sector < 0 || sector >= fat.size) {
                    throw SpreadsheetFormatException("不是有效的 .xls 文件（分配表损坏）")
                }
                val offset = 512L + sector.toLong() * sectorSize
                if (offset + sectorSize > data.size) {
                    throw SpreadsheetFormatException("不是有效的 .xls 文件（流数据越界）")
                }
                val take = minOf(sectorSize.toLong(), remaining).toInt()
                output.write(data, offset.toInt(), take)
                remaining -= take
                sector = fat[sector]
            }
            if (remaining > 0 && size != Long.MAX_VALUE) {
                throw SpreadsheetFormatException("不是有效的 .xls 文件（流长度与分配表不符）")
            }
        }

        private fun appendMiniChain(start: Int, size: Long, output: java.io.ByteArrayOutputStream) {
            var sector = start
            var remaining = size
            var guard = 0
            while (sector != END_OF_CHAIN && remaining > 0) {
                if (guard++ > miniFat.size + 1 || sector < 0 || sector >= miniFat.size) {
                    throw SpreadsheetFormatException("不是有效的 .xls 文件（小型扇区分配表损坏）")
                }
                val offset = sector * miniSectorSize
                if (offset + miniSectorSize > miniStream.size) {
                    throw SpreadsheetFormatException("不是有效的 .xls 文件（小型流数据越界）")
                }
                val take = minOf(miniSectorSize.toLong(), remaining).toInt()
                output.write(miniStream, offset, take)
                remaining -= take
                sector = miniFat[sector]
            }
            if (remaining > 0) throw SpreadsheetFormatException("不是有效的 .xls 文件（小型流长度异常）")
        }

        private fun buildFat(firstDifatSector: Int, difatSectorCount: Int): IntArray {
            val difat = mutableListOf<Int>()
            for (i in 0 until 109) {
                val value = readU32(data, 76 + 4 * i)
                if (value != FREE_SECTOR && value != END_OF_CHAIN) difat += value
            }
            var sector = firstDifatSector
            var left = difatSectorCount
            var guard = 0
            while (sector != END_OF_CHAIN && left > 0) {
                if (guard++ > 65536 || sector < 0 || 512L + sector.toLong() * sectorSize + sectorSize > data.size) {
                    throw SpreadsheetFormatException("不是有效的 .xls 文件（DIFAT 损坏）")
                }
                val offset = (512L + sector.toLong() * sectorSize).toInt()
                for (i in 0 until sectorSize / 4 - 1) {
                    val value = readU32(data, offset + 4 * i)
                    if (value != FREE_SECTOR && value != END_OF_CHAIN) difat += value
                }
                sector = readU32(data, offset + sectorSize - 4)
                left--
            }
            if (difat.size > 4096) throw SpreadsheetFormatException("不是有效的 .xls 文件（DIFAT 异常）")
            val entriesPerSector = sectorSize / 4
            val fat = IntArray(difat.size * entriesPerSector) { FREE_SECTOR }
            difat.forEachIndexed { index, fatSector ->
                if (fatSector < 0 || 512L + fatSector.toLong() * sectorSize + sectorSize > data.size) {
                    throw SpreadsheetFormatException("不是有效的 .xls 文件（FAT 扇区越界）")
                }
                val offset = (512L + fatSector.toLong() * sectorSize).toInt()
                for (i in 0 until entriesPerSector) {
                    fat[index * entriesPerSector + i] = readU32(data, offset + 4 * i)
                }
            }
            return fat
        }

        private fun readDirectory(firstDirSector: Int): List<Entry> {
            val directory = java.io.ByteArrayOutputStream()
            appendChain(firstDirSector, Long.MAX_VALUE, directory)
            val bytes = directory.toByteArray()
            val result = mutableListOf<Entry>()
            var offset = 0
            while (offset + 128 <= bytes.size) {
                val nameLength = readU16(bytes, offset + 64).toInt()
                val type = bytes[offset + 66].toInt() and 0xFF
                if (nameLength >= 2 && (type == 1 || type == 2 || type == 5)) {
                    val chars = nameLength / 2 - 1
                    val name = buildString {
                        for (i in 0 until chars.coerceAtMost(31)) {
                            val lo = bytes[offset + 2 * i].toInt() and 0xFF
                            val hi = bytes[offset + 2 * i + 1].toInt() and 0xFF
                            append(((hi shl 8) or lo).toChar())
                        }
                    }
                    val startSector = readU32(bytes, offset + 116)
                    val size = readU32(bytes, offset + 120).toLong() and 0xFFFFFFFFL
                    result += Entry(name, type == 2, startSector, size)
                }
                offset += 128
            }
            return result
        }
    }

    // ---------------------------------------------------------------- BIFF8 workbook stream

    private class SheetBuilder {
        val cells = HashMap<Long, String>()
        val merges = mutableListOf<XlsMerge>()
        private var maxRow = -1
        private var maxCol = -1

        fun setCell(row: Int, col: Int, value: String) {
            if (row !in 0 until SpreadsheetTimetableParser.MAX_ROWS ||
                col !in 0 until SpreadsheetTimetableParser.MAX_COLUMNS) {
                throw SpreadsheetInputTooLargeException()
            }
            if (value.isEmpty()) return
            if (value.length > SpreadsheetTimetableParser.MAX_CELL_CHARS) {
                throw SpreadsheetInputTooLargeException()
            }
            cells[row.toLong() * SpreadsheetTimetableParser.MAX_COLUMNS + col] =
                value
            if (row > maxRow) maxRow = row
            if (col > maxCol) maxCol = col
        }

        fun addMerge(merge: XlsMerge) {
            if (merges.size > SpreadsheetTimetableParser.MAX_ROWS * SpreadsheetTimetableParser.MAX_COLUMNS) {
                throw SpreadsheetInputTooLargeException()
            }
            if (merge.firstRow < 0 || merge.lastRow < merge.firstRow || merge.firstCol < 0 || merge.lastCol < merge.firstCol ||
                merge.lastRow >= SpreadsheetTimetableParser.MAX_ROWS || merge.lastCol >= SpreadsheetTimetableParser.MAX_COLUMNS) {
                return
            }
            merges += merge
        }

        fun build(): XlsSheet {
            val width = (maxCol + 1).coerceAtMost(SpreadsheetTimetableParser.MAX_COLUMNS)
            val rows = List(maxRow + 1) { row ->
                MutableList(width) { col -> cells[row.toLong() * SpreadsheetTimetableParser.MAX_COLUMNS + col].orEmpty() }
            }
            return XlsSheet(rows, merges.toList())
        }
    }

    private fun parseWorkbookStream(stream: ByteArray): XlsWorkbook {
        if (stream.size < 4 || readU16(stream, 0) != RECORD_BOF) {
            throw SpreadsheetFormatException("不是有效的 .xls 文件（缺少 Workbook 流）")
        }
        val sst = mutableListOf<String>()
        var sstChunks: MutableList<ByteArray>? = null
        val sheetPositions = mutableListOf<Int>()
        val sheetsByStart = LinkedHashMap<Int, SheetBuilder>()
        var current: SheetBuilder? = null
        var currentStart = -1
        var depth = 0
        var versionChecked = false
        var pendingFormulaCell: Pair<Int, Int>? = null
        var dateSystem1904 = false

        var position = 0
        while (position + 4 <= stream.size) {
            val id = readU16(stream, position)
            val length = readU16(stream, position + 2)
            if (position + 4 + length > stream.size) {
                throw SpreadsheetFormatException("不是有效的 .xls 文件（记录长度越界）")
            }
            val payload = stream.copyOfRange(position + 4, position + 4 + length)
            val recordStart = position
            position += 4 + length

            if (id == RECORD_BOF) {
                if (payload.size < 4) throw SpreadsheetFormatException("不是有效的 .xls 文件（BOF 记录异常）")
                val version = readU16(payload, 0)
                if (!versionChecked) {
                    if (version < 0x0600) {
                        throw SpreadsheetFormatException("此 .xls 为旧版 BIFF5 及更早格式，请用 Excel/WPS 另存为 .xlsx 后再导入")
                    }
                    versionChecked = true
                }
                val type = readU16(payload, 2)
                when {
                    type == 0x0010 && current == null -> {
                        current = SheetBuilder()
                        currentStart = recordStart
                        depth = 1
                    }
                    current != null -> depth++
                }
                continue
            }
            if (id == RECORD_EOF) {
                if (current != null && --depth == 0) {
                    sheetsByStart[currentStart] = current
                    current = null
                }
                continue
            }
            if (current != null && depth == 1) {
                pendingFormulaCell = readSheetRecord(current, id, payload, pendingFormulaCell, sst)
            } else {
                when (id) {
                    RECORD_FILEPASS -> throw SpreadsheetFormatException("该 Excel 文件已加密，请先解除密码保护再导入")
                    RECORD_DATE_MODE -> if (payload.size >= 2) dateSystem1904 = readU16(payload, 0) == 1
                    RECORD_SST -> sstChunks = mutableListOf(payload)
                    RECORD_CONTINUE -> sstChunks?.add(payload)
                    RECORD_BOUNDSHEET -> visibleSheetPosition(payload, sheetPositions.size)?.let { sheetPositions += it }
                    else -> {
                        if (sstChunks != null) {
                            sst += parseSst(sstChunks)
                            sstChunks = null
                        }
                    }
                }
            }
        }
        sstChunks?.let { sst += parseSst(it) }

        if (sheetsByStart.isEmpty()) throw SpreadsheetFormatException("Excel 文件没有可读取的工作表")
        // 隐藏的工作表已从 sheetPositions 剔除；仅当流中没有任何 BOUNDSHEET 时才退回流解析顺序。
        val ordered = sheetPositions.distinct().mapNotNull { sheetsByStart[it] }
        val sheets = if (sheetPositions.isEmpty() || ordered.isEmpty()) sheetsByStart.values.toList() else ordered
        return XlsWorkbook(sheets.map { it.build() }, dateSystem1904)
    }

    /**
     * 单条 BOUNDSHEET 记录 → 可见工作表在 Workbook 流中的偏移；隐藏/深度隐藏或记录不完整返回 null。
     * grbit 的 bit0-1 是 hsState：0 可见、1 隐藏、2 深度隐藏（[MS-XLS] 2.5.191）。
     */
    internal fun visibleSheetPosition(payload: ByteArray, declaredSheets: Int): Int? {
        if (payload.size < 8) return null
        if (payload[4].toInt() and 0x03 != 0) return null
        if (declaredSheets >= MAX_SHEETS) throw SpreadsheetInputTooLargeException()
        return readU32(payload, 0)
    }

    private fun readSheetRecord(
        sheet: SheetBuilder,
        id: Int,
        payload: ByteArray,
        pendingFormulaCell: Pair<Int, Int>?,
        sst: List<String>
    ): Pair<Int, Int>? {
        when (id) {
            RECORD_LABELSST -> if (payload.size >= 10) {
                val index = readU32(payload, 6)
                sheet.setCell(readU16(payload, 0), readU16(payload, 2), sstGet(sst, index))
            }
            RECORD_LABEL -> if (payload.size >= 9) {
                val text = readXlString(payload, 6, grbitBytes = 1)
                sheet.setCell(readU16(payload, 0), readU16(payload, 2), text)
            }
            RECORD_RSTRING -> if (payload.size >= 10) {
                val text = readXlString(payload, 6, grbitBytes = 2)
                sheet.setCell(readU16(payload, 0), readU16(payload, 2), text)
            }
            RECORD_NUMBER -> if (payload.size >= 14) {
                sheet.setCell(readU16(payload, 0), readU16(payload, 2), numberToString(Double.fromBits(readU64(payload, 6))))
            }
            RECORD_RK -> if (payload.size >= 10) {
                sheet.setCell(readU16(payload, 0), readU16(payload, 2), numberToString(decodeRk(readU32(payload, 6))))
            }
            RECORD_MULRK -> {
                val count = (payload.size - 6) / 6
                if (payload.size >= 8 && count > 0) {
                    val row = readU16(payload, 0)
                    val firstCol = readU16(payload, 2)
                    for (i in 0 until count) {
                        sheet.setCell(row, firstCol + i, numberToString(decodeRk(readU32(payload, 4 + i * 6 + 2))))
                    }
                }
            }
            RECORD_FORMULA -> {
                if (payload.size >= 14) {
                    val row = readU16(payload, 0)
                    val col = readU16(payload, 2)
                    val isSpecial = payload[12] == 0xFF.toByte() && payload[13] == 0xFF.toByte()
                    if (isSpecial) {
                        return if (payload[6].toInt() == 0) row to col else {
                            if (payload[6].toInt() == 1) {
                                sheet.setCell(row, col, if (payload[8].toInt() != 0) "1" else "0")
                            }
                            null
                        }
                    }
                    sheet.setCell(row, col, numberToString(Double.fromBits(readU64(payload, 6))))
                }
            }
            RECORD_STRING -> {
                val cell = pendingFormulaCell
                if (cell != null && payload.size >= 3) {
                    sheet.setCell(cell.first, cell.second, readXlString(payload, 0, grbitBytes = 1))
                }
            }
            RECORD_MERGEDCELLS -> {
                var offset = 0
                while (offset + 8 <= payload.size) {
                    sheet.addMerge(
                        XlsMerge(
                            firstRow = readU16(payload, offset),
                            lastRow = readU16(payload, offset + 2),
                            firstCol = readU16(payload, offset + 4),
                            lastCol = readU16(payload, offset + 6)
                        )
                    )
                    offset += 8
                }
            }
        }
        return null
    }

    private fun sstGet(sst: List<String>, index: Int): String =
        if (index in sst.indices) sst[index]
        else throw SpreadsheetFormatException("共享字符串索引超出范围（文件可能已损坏）")

    private fun parseSst(chunks: List<ByteArray>): List<String> {
        val reader = ChunkReader(chunks)
        reader.readU32()
        val uniqueCount = reader.readU32()
        if (uniqueCount < 0 || uniqueCount > MAX_SST_STRINGS) throw SpreadsheetInputTooLargeException()
        val strings = ArrayList<String>(uniqueCount)
        repeat(uniqueCount) { strings += readRichString(reader) }
        return strings
    }

    /** XLUnicodeRichExtendedString, shared by the SST (with continuations) and RSTRING. */
    private fun readRichString(reader: ChunkReader): String {
        val charCount = reader.readU16()
        val flags = reader.readByte()
        var highByte = flags and 0x01 != 0
        val runCount = if (flags and 0x08 != 0) reader.readU16() else 0
        val extBytes = if (flags and 0x04 != 0) reader.readU32() else 0

        val builder = StringBuilder(minOf(charCount, SpreadsheetTimetableParser.MAX_CELL_CHARS))
        var remaining = charCount
        while (remaining > 0) {
            if (reader.atChunkStart) highByte = reader.readByte() and 0x01 != 0
            if (highByte) {
                val lo = reader.readByte()
                val hi = reader.readByte()
                builder.append(((hi shl 8) or lo).toChar())
            } else {
                builder.append(reader.readByte().toChar())
            }
            remaining--
        }
        reader.skipBytes(runCount * 4 + extBytes)
        return builder.toString()
    }

    /** Plain XLUnicodeString inside a single record payload (LABEL / STRING records). */
    private fun readXlString(payload: ByteArray, offset: Int, grbitBytes: Int): String {
        if (offset + 2 + grbitBytes > payload.size) return ""
        val charCount = readU16(payload, offset)
        val flags = payload[offset + 2].toInt() and 0xFF
        val highByte = flags and 0x01 != 0
        var pos = offset + 2 + grbitBytes
        val builder = StringBuilder(minOf(charCount, SpreadsheetTimetableParser.MAX_CELL_CHARS))
        repeat(charCount) {
            if (pos >= payload.size) return@repeat
            if (highByte) {
                val lo = payload[pos].toInt() and 0xFF
                val hi = payload.getOrElse(pos + 1) { 0 }.toInt() and 0xFF
                builder.append(((hi shl 8) or lo).toChar())
                pos += 2
            } else {
                builder.append(payload[pos].toInt().toChar())
                pos++
            }
        }
        return builder.toString()
    }

    private class ChunkReader(private val chunks: List<ByteArray>) {
        private var chunk = 0
        private var position = 0
        val atChunkStart: Boolean get() = position == 0

        fun readByte(): Int {
            if (chunk >= chunks.size) throw SpreadsheetFormatException("不是有效的 .xls 文件（SST 数据越界）")
            val bytes = chunks[chunk]
            val value = bytes[position].toInt() and 0xFF
            if (++position >= bytes.size) {
                chunk++
                position = 0
            }
            return value
        }

        fun readU16(): Int = readByte() or (readByte() shl 8)

        fun readU32(): Int {
            var value = 0L
            repeat(4) { value = value or (readByte().toLong() shl (8 * it)) }
            return value.toInt()
        }

        fun skipBytes(count: Int) {
            repeat(count) { readByte() }
        }
    }

    private fun decodeRk(rk: Int): Double = if (rk and 0x02 != 0) {
        val integer = rk shr 2
        if (rk and 0x01 != 0) integer / 100.0 else integer.toDouble()
    } else {
        val value = Double.fromBits((rk.toLong() and 0xFFFFFFFFL) shl 32)
        if (rk and 0x01 != 0) value / 100.0 else value
    }

    private fun numberToString(value: Double): String = when {
        value.isNaN() || value.isInfinite() -> ""
        value == Math.floor(value) && Math.abs(value) < 1e15 -> value.toLong().toString()
        else -> value.toString()
    }

    private fun readU16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU32(data: ByteArray, offset: Int): Int {
        var value = 0L
        for (i in 0 until 4) value = value or ((data[offset + i].toLong() and 0xFF) shl (8 * i))
        return value.toInt()
    }

    private fun readU64(data: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) value = value or ((data[offset + i].toLong() and 0xFF) shl (8 * i))
        return value
    }

    private val OLE2_SIGNATURE = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )
}
