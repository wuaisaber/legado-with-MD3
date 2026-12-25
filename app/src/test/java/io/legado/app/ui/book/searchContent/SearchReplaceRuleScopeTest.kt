package io.legado.app.ui.book.searchContent

import android.app.Application
import androidx.room.Room
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 搜索页「全部替换」落成的规则必须只对目标书生效（ContentProcessor 通过
 * `findEnabledByContentScope` 取规则），否则替换会误伤其他书。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SearchReplaceRuleScopeTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `rule built from search matches only its own book`() {
        val book = Book(
            bookUrl = "https://source.example/book/1",
            name = "万古神帝",
            author = "飞天鱼",
            origin = "https://source.example",
        )
        val other = Book(
            bookUrl = "https://other.example/book/2",
            name = "另一本书",
            author = "某作者",
            origin = "https://other.example",
        )
        db.replaceRuleDao.insert(
            buildSearchReplaceRule(
                book = book,
                query = "紫茜",
                replacement = "紫霞",
                isRegex = false,
                order = 1,
                id = 1L,
            )
        )

        val matched = db.replaceRuleDao.findEnabledByContentScope(book.name, book.origin)

        assertEquals(1, matched.size)
        assertEquals("紫茜", matched.single().pattern)
        assertEquals("紫霞", matched.single().replacement)
        assertFalse(matched.single().isRegex)
        assertTrue(matched.single().scopeContent)
        assertFalse(matched.single().scopeTitle)
        assertTrue(db.replaceRuleDao.findEnabledByContentScope(other.name, other.origin).isEmpty())
        // 标题作用域不应命中：替换只作用于正文，不改章名。
        assertTrue(db.replaceRuleDao.findEnabledByTitleScope(book.name, book.origin).isEmpty())
    }

    @Test
    fun `local book rule matches by its name and local origin`() {
        val localBook = Book(
            bookUrl = "/storage/emulated/0/Books/本地书.txt",
            name = "本地书",
            author = "",
            origin = "loc_book",
        )
        db.replaceRuleDao.insert(
            buildSearchReplaceRule(
                book = localBook,
                query = "旧词",
                replacement = "新词",
                isRegex = false,
                order = 1,
                id = 2L,
            )
        )

        val matched = db.replaceRuleDao.findEnabledByContentScope(localBook.name, localBook.origin)

        assertEquals(1, matched.size)
        assertEquals("新词", matched.single().replacement)
    }
}
