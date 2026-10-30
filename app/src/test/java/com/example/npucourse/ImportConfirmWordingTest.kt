package com.example.npucourse

import com.example.npucourse.domain.importer.CourseImportDiff
import com.example.npucourse.ui.screens.importer.importConfirmLabel
import com.example.npucourse.ui.screens.importer.isFreshImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首次导入与覆盖导入的确认措辞分流：新用户不应在空课表上看到"替换"。 */
class ImportConfirmWordingTest {

    private fun diff(removed: Int, updated: Int = 0, unchanged: Int = 0) = CourseImportDiff(
        existingCount = removed, incomingCount = 5, addedCount = 5,
        updatedCount = updated, unchangedCount = unchanged, removedCount = removed
    )

    @Test
    fun `首次导入使用确认导入措辞`() {
        assertTrue(isFreshImport(diff(removed = 0)))
        assertEquals("确认导入", importConfirmLabel(isImporting = false, diff = diff(removed = 0)))
    }

    @Test
    fun `覆盖导入使用替换措辞`() {
        assertFalse(isFreshImport(diff(removed = 3)))
        assertEquals("替换所选课表", importConfirmLabel(isImporting = false, diff = diff(removed = 3)))
    }

    @Test
    fun `无预览差异时不按首次导入处理`() {
        assertFalse(isFreshImport(null))
        assertEquals("替换所选课表", importConfirmLabel(isImporting = false, diff = null))
    }

    @Test
    fun `保存中显示正在保存`() {
        assertEquals("正在保存", importConfirmLabel(isImporting = true, diff = diff(removed = 0)))
    }

    @Test
    fun `仅更新或未变课时也视为覆盖`() {
        assertFalse(isFreshImport(diff(removed = 0, updated = 2)))
        assertFalse(isFreshImport(diff(removed = 0, unchanged = 2)))
    }
}
