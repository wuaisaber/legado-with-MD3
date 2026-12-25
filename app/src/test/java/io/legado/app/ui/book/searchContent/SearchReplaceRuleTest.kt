package io.legado.app.ui.book.searchContent

import io.legado.app.data.entities.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchReplaceRuleTest {

    @Test
    fun `rule keeps the search term and replacement with book scope`() {
        val book = Book(
            bookUrl = "https://example.com/book/1",
            name = "万古神帝",
            author = "飞天鱼",
            origin = "https://example.com",
        )

        val rule = buildSearchReplaceRule(
            book = book,
            query = "紫茜",
            replacement = "紫霞",
            isRegex = false,
            order = 7,
            id = 42L,
        )

        assertEquals(42L, rule.id)
        assertEquals("紫茜", rule.pattern)
        assertEquals("紫霞", rule.replacement)
        assertFalse(rule.isRegex)
        assertTrue(rule.isEnabled)
        assertTrue(rule.scopeContent)
        assertFalse(rule.scopeTitle)
        assertEquals(7, rule.order)
        assertEquals("万古神帝;https://example.com", rule.scope)
        assertEquals("查找替换：紫茜 → 紫霞", rule.name)
    }

    @Test
    fun `regex mode is carried into the rule`() {
        val book = Book(name = "测试书", origin = "loc_book")
        val rule = buildSearchReplaceRule(
            book = book,
            query = "第(\\d+)章",
            replacement = "第\$1节",
            isRegex = true,
            order = 0,
        )
        assertTrue(rule.isRegex)
        assertEquals("第(\\d+)章", rule.pattern)
        assertEquals("第\$1节", rule.replacement)
    }

    @Test
    fun `scope does not repeat the origin when it equals the book name`() {
        val book = Book(name = "同名", origin = "同名")
        assertEquals("同名", buildSearchReplaceRuleScope(book))
    }

    @Test
    fun `long terms are shortened in the rule name`() {
        val name = buildSearchReplaceRuleName("一二三四五六七八九十十一十二十三", "甲乙丙丁戊己庚辛壬癸子丑寅卯")
        assertEquals("查找替换：一二三四五六七八九十十一… → 甲乙丙丁戊己庚辛壬癸子丑…", name)
    }
}
