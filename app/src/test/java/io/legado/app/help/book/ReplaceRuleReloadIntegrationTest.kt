package io.legado.app.help.book

import android.app.Application
import android.os.Looper
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.repository.HighlightRuleRepository
import io.legado.app.data.repository.ReadStyleConfigStore
import io.legado.app.data.repository.ReadStyleRepository
import io.legado.app.data.repository.ReplaceRuleRepository
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.domain.model.settings.ReadAloudSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.ui.book.read.ReadReplaceRuleDelegate
import io.legado.app.ui.book.read.ReplaceRuleItemUi
import io.legado.app.ui.book.searchContent.buildSearchReplaceRule
import io.legado.app.utils.GSON
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.util.UUID

/**
 * 搜索页「全部替换」把规则写进替换净化表，阅读页靠 `ReplaceRuleRepository.ruleChanges`
 * 重载当前章。这里验证：规则启用 → 正文被替换；停用/删除规则 → 原文必须恢复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReplaceRuleReloadIntegrationTest {

    private class ReadGateway : ReadSettingsGateway {
        override val settings = MutableStateFlow(ReadSettings())
        override val currentSettings get() = settings.value
        override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
            settings.value = transform(settings.value)
        }
    }

    private class OtherGateway : OtherSettingsGateway {
        override val settings = MutableStateFlow(OtherSettings())
        override val currentSettings get() = settings.value
        override suspend fun update(transform: (OtherSettings) -> OtherSettings) {
            settings.value = transform(settings.value)
        }
    }

    private class AloudGateway : ReadAloudSettingsGateway {
        override val settings = MutableStateFlow(ReadAloudSettings())
        override val currentSettings get() = settings.value
        override suspend fun update(transform: (ReadAloudSettings) -> ReadAloudSettings) {
            settings.value = transform(settings.value)
        }
    }

    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val read = ReadGateway()
    private val other = OtherGateway()
    private lateinit var book: Book
    private lateinit var chapter: BookChapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var previousBook: Book? = null
    private val bookField get() = ReadBook::class.java.getDeclaredField("book").apply { isAccessible = true }

    @Before
    fun setup() {
        val context = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        AppConfigStore.init(context)
        stopKoin()
        startKoin {
            modules(module {
                single<ReadSettingsGateway> { read }
                single<OtherSettingsGateway> { other }
                single<ReadAloudSettingsGateway> { AloudGateway() }
            })
        }
        fixture = InMemoryAppDatabaseFixture(context)
        val db = fixture.database
        val styleRepository = ReadStyleRepository(HighlightRuleRepository(db.highlightRuleDao, context))
        val config = ReadBookConfig.Config(paragraphIndent = "")
        File(styleRepository.configFilePath).writeText(GSON.toJson(List(6) { config }))
        File(styleRepository.shareConfigFilePath).writeText(GSON.toJson(config))
        ReadBookConfig.initialize(ReadStyleConfigStore(styleRepository), read)
        book = Book(
            name = "replace-reload-${UUID.randomUUID()}",
            author = "fixture",
            origin = "https://fixture.example",
            bookUrl = "https://fixture.example/${UUID.randomUUID()}",
        )
        chapter = BookChapter(bookUrl = book.bookUrl, index = 0, title = "第一章", url = "chapter-0")
        db.bookDao.insert(book)
        db.bookChapterDao.insert(chapter)
        previousBook = ReadBook.book
        bookField.set(null, book)
        ReadBook.upData(book)
        ReadBook.clearTextChapter()
    }

    @After
    fun teardown() {
        scope.cancel()
        BookHelp.delContent(book, chapter)
        bookField.set(null, previousBook)
        fixture.close()
        stopKoin()
    }

    @Test
    fun `disabling and deleting a search replace rule restores the original chapter text`() = runBlocking {
        assertNull(BookHelp.saveContent(book, chapter, ORIGINAL_TEXT, null))
        val repository = ReplaceRuleRepository(fixture.database.replaceRuleDao)
        val delegate = ReadReplaceRuleDelegate(
            scope = scope,
            replaceRuleRepository = repository,
            host = object : ReadReplaceRuleDelegate.Host {
                override fun updateAllReplaceRules(rules: List<ReplaceRuleItemUi>) = Unit
                override fun updateUseReplaceRule(enabled: Boolean) = Unit
            },
        )
        delegate.start()

        ReadBook.loadContentAwait(0, upContent = false)
        assertTrue(currentText(), currentText().contains("紫茜"))
        assertFalse(currentText(), currentText().contains("紫霞"))

        // 搜索页「全部替换」落下的规则：插入后正文应变为替换后的文字。
        val rule = buildSearchReplaceRule(
            book = book,
            query = "紫茜",
            replacement = "紫霞",
            isRegex = false,
            order = repository.getNextOrder(),
        )
        repository.insert(rule)
        awaitText { it.contains("紫霞") }

        // 在替换净化里停用规则：原文必须恢复。
        repository.setEnabled(rule.id, false)
        awaitText { it.contains("紫茜") && !it.contains("紫霞") }

        // 重新启用后删除规则：原文同样必须恢复。
        repository.setEnabled(rule.id, true)
        awaitText { it.contains("紫霞") }
        repository.delete(rule)
        awaitText { it.contains("紫茜") && !it.contains("紫霞") }
    }

    @Test
    fun `re-entering the same book reloads content when rules changed while reader was away`() = runBlocking {
        assertNull(BookHelp.saveContent(book, chapter, ORIGINAL_TEXT, null))
        val repository = ReplaceRuleRepository(fixture.database.replaceRuleDao)
        ReadBook.loadContentAwait(0, upContent = false)
        assertTrue(currentText(), currentText().contains("紫茜"))

        // 搜索页「全部替换」落规则后正文变成替换后的文字（不启动阅读页订阅，模拟阅读页不在前台）。
        val rule = buildSearchReplaceRule(
            book = book,
            query = "紫茜",
            replacement = "紫霞",
            isRegex = false,
            order = repository.getNextOrder(),
        )
        repository.insert(rule)
        ReadBook.reloadContentAfterRuleChange()
        awaitText { it.contains("紫霞") }

        // 离开阅读页期间在替换净化里删除规则：处理器规则已刷新，但阅读页窗口仍是旧正文。
        fixture.database.replaceRuleDao.delete(rule)
        ContentProcessor.upReplaceRules()
        assertTrue(currentText(), currentText().contains("紫霞"))

        // 重新进入同一本书（upData 复用窗口）：规则指纹已变，必须丢弃旧窗口重新加载原文。
        ReadBook.upData(book)
        ReadBook.loadOrUpContent()
        awaitText { it.contains("紫茜") && !it.contains("紫霞") }
    }

    private fun currentText(): String =
        ReadBook.readerChapterInputWindow.current?.source?.semanticContent.orEmpty()

    private suspend fun awaitText(predicate: (String) -> Boolean) {
        withTimeout(5_000) {
            while (!predicate(currentText())) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
    }

    private companion object {
        const val ORIGINAL_TEXT = "紫茜走了进来，紫茜说道。"
    }
}
