package com.example.npucourse.domain.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/** BOUNDSHEET 可见性解析：hsState 位于 grbit 低字节的 bit0-1，而不是 sheet 名长度字节。 */
class XlsWorkbookBoundsheetTest {

    /** [MS-XLS] 2.4.89：lbPlyPos(4) + grbit(2) + cch(1) + flags(1) + name。 */
    private fun payload(hsState: Int, position: Int = 0x00004321, name: String = "Sheet1") =
        ByteArray(8 + name.length).also { bytes ->
            bytes[0] = (position and 0xFF).toByte()
            bytes[1] = ((position shr 8) and 0xFF).toByte()
            bytes[2] = ((position shr 16) and 0xFF).toByte()
            bytes[3] = ((position shr 24) and 0xFF).toByte()
            bytes[4] = hsState.toByte()
            bytes[5] = 0x00
            bytes[6] = name.length.toByte() // cch：旧实现误把该字节当成可见性判据
            bytes[7] = 0x00
            name.forEachIndexed { index, char -> bytes[8 + index] = char.code.toByte() }
        }

    @Test
    fun visibleSheetKeepsItsDeclaredPosition() {
        assertEquals(0x4321, XlsWorkbookReader.visibleSheetPosition(payload(0), declaredSheets = 0))
    }

    @Test
    fun hiddenSheetIsNotCollected() {
        assertNull(XlsWorkbookReader.visibleSheetPosition(payload(1), declaredSheets = 0))
    }

    @Test
    fun veryHiddenSheetIsNotCollected() {
        assertNull(XlsWorkbookReader.visibleSheetPosition(payload(2), declaredSheets = 0))
    }

    @Test
    fun sheetLimitOnlyCountsVisibleSheets() {
        try {
            XlsWorkbookReader.visibleSheetPosition(payload(0), declaredSheets = XlsWorkbookReader.MAX_SHEETS)
            fail("可见工作表超过 256 上限必须拒绝")
        } catch (_: SpreadsheetInputTooLargeException) {
        }
        // 隐藏表即使达到上限也不计入，也不应抛出。
        assertNull(XlsWorkbookReader.visibleSheetPosition(payload(1), declaredSheets = XlsWorkbookReader.MAX_SHEETS))
    }
}
