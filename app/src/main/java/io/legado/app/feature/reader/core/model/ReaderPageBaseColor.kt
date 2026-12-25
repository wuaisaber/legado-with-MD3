package io.legado.app.feature.reader.core.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * 阅读页底色必须不透明。
 *
 * 分页模式每页自绘底色（[io.legado.app.feature.reader.ReaderCanvasSurface] 里
 * `modifier.background(background)`）并靠它遮住下层页。透明主题下
 * `colorScheme.surface` / `background` 是 [Color.Transparent]，自定义主题也可能给出带 alpha
 * 的底色；一旦页面底色透底：
 * - 覆盖/滑动/视差翻页时，上层的“前一页”会透出下层当前页的正文，表现为前一页文字半透明、
 *   两页文字重叠（向后翻时下一页被裁剪在揭示区，所以只有向前翻明显）；
 * - 仿真翻页的快照位图同样带透明背景，折页两侧会互相透出文字。
 *
 * 这里把非不透明底色叠到不透明的兜底底色上，保证页面（以及快照）始终不透明。
 */
fun opaqueReaderPageBaseColor(color: Color, opaqueFallback: Color): Color {
    val fallback = opaqueFallback.copy(alpha = 1f)
    if (color.alpha >= 1f) return color
    return color.compositeOver(fallback).copy(alpha = 1f)
}
