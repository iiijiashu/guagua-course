package com.example.npucourse.domain.importer

import java.io.ByteArrayInputStream
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 缺少 Workbook 流的 OLE2 容器：含 EncryptedPackage 时必须明确报“已加密”。 */
class XlsEncryptedPackageTest {

    private fun ole2(streamName: String, streamBytes: ByteArray): ByteArray {
        val data = ByteArray(2048)
        // ---- header（512 字节）：扇区 512B，目录在扇区 0，FAT 在扇区 2 ----
        byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        ).copyInto(data)
        fun putU16(offset: Int, value: Int) {
            data[offset] = (value and 0xFF).toByte(); data[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }
        fun putU32(offset: Int, value: Long) {
            repeat(4) { i -> data[offset + i] = ((value shr (8 * i)) and 0xFF).toInt().toByte() }
        }
        putU16(30, 9) // 2^9 = 512 字节扇区
        putU32(48, 0) // first directory sector
        putU32(56, 512) // mini cutoff：流一律走普通扇区链
        putU32(60, 0xFFFFFFFE) // first mini FAT = ENDOFCHAIN
        putU32(64, 0) // mini FAT sector count
        putU32(68, 0xFFFFFFFE) // first DIFAT sector = ENDOFCHAIN
        putU32(72, 0) // DIFAT sector count
        putU32(76, 2) // DIFAT[0] -> FAT 位于扇区 2
        for (i in 1 until 109) putU32(76 + 4 * i, 0xFFFFFFFFL)
        // ---- 目录（扇区 0，4×128 字节）----
        fun entry(index: Int, name: String, type: Int, startSector: Long, size: Long) {
            val base = 512 + index * 128
            name.forEachIndexed { i, char -> putU16(base + 2 * i, char.code) }
            putU16(base + 64, name.length * 2 + 2)
            data[base + 66] = type.toByte()
            putU32(base + 116, startSector)
            putU32(base + 120, size)
        }
        entry(0, "Root Entry", 5, 0xFFFFFFFE, 0)
        entry(1, streamName, 2, 1, streamBytes.size.toLong())
        streamBytes.copyInto(data, 1024) // 扇区 1：流内容
        // ---- FAT（扇区 2）：目录与流各自成一条 END_OF_CHAIN ----
        putU32(1536, 0xFFFFFFFE)
        putU32(1540, 0xFFFFFFFE)
        for (i in 2 until 128) putU32(1536 + 4 * i, 0xFFFFFFFFL)
        return data
    }

    @Test
    fun missingWorkbookStreamWithEncryptedPackageReportsEncryption() {
        try {
            XlsWorkbookReader.readWorkbook(ole2("EncryptedPackage", ByteArray(512)))
            fail("缺少 Workbook 流的加密容器必须拒绝导入")
        } catch (expected: SpreadsheetFormatException) {
            assertTrue(
                "应提示解除密码保护；实际：${expected.message}",
                expected.message.orEmpty().contains("已加密")
            )
        }
    }

    @Test
    fun missingWorkbookStreamWithoutEncryptedPackageKeepsGenericError() {
        try {
            XlsWorkbookReader.readWorkbook(ole2("SomethingElse", ByteArray(512)))
            fail("既无 Workbook 也未加密的容器必须拒绝导入")
        } catch (expected: SpreadsheetFormatException) {
            assertTrue(
                "应保留通用格式错误提示；实际：${expected.message}",
                expected.message.orEmpty().contains("缺少工作簿数据")
            )
        }
    }
}
