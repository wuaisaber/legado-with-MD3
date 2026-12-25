package io.legado.app.ui.book.searchContent

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReplaceRule

/**
 * 把全文搜索里的「查找 → 替换」落成一条本书作用域的净化规则。
 *
 * 在线书的正文来自书源，客户端改不了源站，也没有必要先把整本书缓存下来：净化规则持久化在
 * `replace_rules` 表里，[io.legado.app.help.book.ContentProcessor] 每次处理章节正文时都会应用
 * （已缓存章节、之后才下载的章节、以及重新缓存后都生效），并随书源规则一起进入朗读、搜索等
 * 其他读正文的路径。规则按书名/来源限定作用域，用户可在「替换净化」里随时停用或删除来撤销。
 */
internal fun buildSearchReplaceRule(
    book: Book,
    query: String,
    replacement: String,
    isRegex: Boolean,
    order: Int,
    id: Long = System.currentTimeMillis(),
): ReplaceRule = ReplaceRule(
    id = id,
    name = buildSearchReplaceRuleName(query, replacement),
    pattern = query,
    replacement = replacement,
    scope = buildSearchReplaceRuleScope(book),
    scopeTitle = false,
    scopeContent = true,
    isEnabled = true,
    isRegex = isRegex,
    timeoutMillisecond = DEFAULT_REPLACE_TIMEOUT_MILLIS,
    order = order,
)

/**
 * 作用域同时带书名和来源，和阅读页选区「替换」入口保持一致：
 * `ReplaceRuleDao` 的匹配条件是 `scope LIKE '%书名%' OR scope LIKE '%来源%'`。
 */
internal fun buildSearchReplaceRuleScope(book: Book): String = buildList {
    val name = book.name.trim()
    if (name.isNotEmpty()) add(name)
    val origin = book.origin.trim()
    if (origin.isNotEmpty() && origin != name) add(origin)
}.joinToString(";")

internal fun buildSearchReplaceRuleName(query: String, replacement: String): String =
    "查找替换：${query.shortenForRuleName()} → ${replacement.shortenForRuleName()}"

private fun String.shortenForRuleName(maxLength: Int = 12): String =
    if (length > maxLength) take(maxLength) + "…" else this

private const val DEFAULT_REPLACE_TIMEOUT_MILLIS = 3000L
