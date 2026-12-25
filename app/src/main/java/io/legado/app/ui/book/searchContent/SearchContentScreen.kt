package io.legado.app.ui.book.searchContent

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.data.entities.SearchContentHistory
import io.legado.app.data.repository.SearchContentChangedException
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveHorizontalPadding
import io.legado.app.ui.widget.components.AppDenseTextField
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.button.series.MediumOutlinedButton
import io.legado.app.ui.widget.components.button.series.MediumToggleButton
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.button.series.SmallToggleButton
import io.legado.app.ui.widget.components.button.series.ToggleStyle
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.lazylist.FastScrollLazyColumn
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchContentRouteScreen(
    onBack: () -> Unit,
    isTopRoute: Boolean,
    autoFocus: Boolean,
    viewModel: SearchContentViewModel,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query = rememberTextFieldState(initialText = state.searchQuery)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var focusPending by rememberSaveable { mutableStateOf(autoFocus) }
    var imeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(state.replaceNotice) {
        val notice = state.replaceNotice ?: return@LaunchedEffect
        val message = when (notice) {
            is SearchReplaceNotice.Replaced ->
                context.getString(R.string.search_replace_done, notice.count)
            SearchReplaceNotice.InvalidRegex ->
                context.getString(R.string.search_replace_invalid_regex)
            SearchReplaceNotice.NoMatches ->
                context.getString(R.string.search_replace_no_matches)
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.onIntent(SearchContentIntent.ConsumeReplaceNotice)
    }
    val currentChapterResult = remember(state.searchResults, state.durChapterIndex) {
        state.searchResults.indexOfFirst { it.chapterIndex == state.durChapterIndex }
    }

    LaunchedEffect(viewModel, query, isTopRoute) {
        if (isTopRoute) {
            snapshotFlow { query.text.toString() }.collect { text ->
                viewModel.onIntent(SearchContentIntent.UpdateQuery(text))
            }
        }
    }
    LaunchedEffect(state.resultOpened, isTopRoute) {
        if (state.resultOpened && isTopRoute) onBack()
    }
    LaunchedEffect(isTopRoute, state.shouldAutoScroll, currentChapterResult) {
        if (isTopRoute && state.shouldAutoScroll && currentChapterResult >= 0) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > currentChapterResult }
            listState.scrollToItem(currentChapterResult)
            viewModel.onIntent(SearchContentIntent.MarkAutoScrollDone)
        }
    }

    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val windowHeight = with(density) { windowSize.height.toDp() }
    val windowWidth = with(density) { windowSize.width.toDp() }
    val showHeader = windowHeight >= 480.dp || !imeVisible
    AppModalBottomSheet(
        show = isTopRoute,
        onDismissRequest = onBack,
        title = if (showHeader && windowWidth >= 360.dp) stringResource(R.string.search_content) else null,
        startSheetActions = if (showHeader) {
            persistentListOf(
                SheetAction(
                    icon = Icons.Default.FindReplace,
                    selected = state.replaceEnabled,
                    contentDescription = stringResource(R.string.use_replace_rule),
                    onClick = {
                        viewModel.onIntent(SearchContentIntent.ToggleReplace(!state.replaceEnabled))
                    },
                ),
                SheetAction(
                    icon = Icons.Default.Code,
                    selected = state.regexReplace,
                    contentDescription = stringResource(R.string.use_regex),
                    onClick = {
                        viewModel.onIntent(SearchContentIntent.ToggleRegex(!state.regexReplace))
                    },
                ),
            )
        } else persistentListOf(),
        endSheetAction = when {
            !showHeader -> null
            state.isSearching -> SheetAction(
                icon = Icons.Default.Stop,
                contentDescription = stringResource(R.string.search_content_stop),
                onClick = { viewModel.onIntent(SearchContentIntent.StopSearch) },
            )
            currentChapterResult >= 0 -> SheetAction(
                icon = Icons.Default.MyLocation,
                contentDescription = stringResource(R.string.a11y_locate_current_chapter),
                onClick = { scope.launch { listState.animateScrollToItem(currentChapterResult) } },
            )
            else -> null
        },
        animateContentSize = false,
        contentPaddingEnabled = false,
        modifier = Modifier.heightIn(max = windowHeight * 0.76f),
    ) {
        // Some engines open the sheet in a separate window with its own IME insets.
        val sheetImeVisible = WindowInsets.isImeVisible
        SideEffect { imeVisible = sheetImeVisible }
        SearchContentSheet(
            state = state,
            query = query,
            listState = listState,
            autoFocus = focusPending,
            onAutoFocusConsumed = { focusPending = false },
            onIntent = viewModel::onIntent,
        )
    }
}

@Composable
private fun SearchContentSheet(
    state: SearchContentUiState,
    query: TextFieldState,
    listState: LazyListState,
    autoFocus: Boolean,
    onAutoFocusConsumed: () -> Unit,
    onIntent: (SearchContentIntent) -> Unit,
) {
    val historyListState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var replaceExpanded by rememberSaveable { mutableStateOf(false) }
    val replaceQuery = rememberTextFieldState()
    val hideKeyboard = {
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        Column(Modifier.adaptiveHorizontalPadding()) {
            SearchContentField(
                query = query,
                autoFocus = autoFocus,
                onAutoFocusConsumed = onAutoFocusConsumed,
                onSearch = {
                    onIntent(SearchContentIntent.SubmitSearch(query.text.toString()))
                    hideKeyboard()
                },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.searchResults.isNotEmpty()) {
                    AppText(
                        text = stringResource(R.string.search_result_count, state.searchResults.size),
                        modifier = Modifier.weight(1f),
                        style = LegadoTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                MediumToggleButton(
                    modifier = Modifier.height(denseFieldHeight()),
                    checked = replaceExpanded,
                    onCheckedChange = { replaceExpanded = it },
                    style = ToggleStyle.Tonal,
                    icon = Icons.Default.FindReplace,
                    text = stringResource(R.string.replace),
                )
            }
            AnimatedVisibility(visible = replaceExpanded) {
                SearchReplaceField(
                    query = query,
                    replaceQuery = replaceQuery,
                    state = state,
                    onReplaceAll = {
                        onIntent(SearchContentIntent.ReplaceAll(replaceQuery.text.toString()))
                        hideKeyboard()
                    },
                )
            }
        }

        AnimatedVisibility(visible = state.isSearching) {
            AppLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(Modifier.weight(1f)) {
            val error = state.error
            when {
                error != null -> EmptyMessage(
                    message = when (error) {
                        is SearchContentChangedException -> stringResource(R.string.search_content_changed)
                        else -> error.localizedMessage ?: stringResource(R.string.unknown_error)
                    },
                    modifier = Modifier.fillMaxSize().wrapContentSize(),
                )
                state.searchQuery.isBlank() -> SearchHistoryList(
                    history = state.searchHistory,
                    onlyThisBook = state.historyOnlyThisBook,
                    listState = historyListState,
                    onHistoryClick = {
                        query.setTextAndPlaceCursorAtEnd(it.query)
                        hideKeyboard()
                    },
                    onDeleteHistory = { onIntent(SearchContentIntent.DeleteHistory(it)) },
                    onClearHistory = { onIntent(SearchContentIntent.ClearHistory) },
                    onToggleScope = { onIntent(SearchContentIntent.ToggleHistoryScope) },
                )
                state.searchResults.isNotEmpty() -> FastScrollLazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = state.searchResults,
                        key = { result -> "${result.chapterIndex}:${result.resultCountWithinChapter}" },
                    ) { result ->
                        SearchResultItem(
                            modifier = Modifier.animateItem(),
                            result = result,
                            isEInkMode = state.isEInkMode,
                            isCurrentChapter = result.chapterIndex == state.durChapterIndex,
                            onClick = {
                                hideKeyboard()
                                onIntent(SearchContentIntent.OpenResult(result))
                            },
                        )
                    }
                }
                !state.isSearching -> EmptyMessage(
                    message = stringResource(R.string.search_content_no_matches),
                    modifier = Modifier.fillMaxSize().wrapContentSize(),
                )
            }
        }
    }
}

@Composable
private fun SearchContentField(
    query: TextFieldState,
    autoFocus: Boolean,
    onAutoFocusConsumed: () -> Unit,
    onSearch: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus, windowInfo) {
        if (autoFocus) {
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            withFrameNanos { }
            if (focusRequester.requestFocus(FocusDirection.Enter)) {
                keyboardController?.show()
                onAutoFocusConsumed()
            }
        }
    }

    val label = stringResource(R.string.search_content)
    val placeholder = stringResource(R.string.search_placeholder)
    AppDenseTextField(
        state = query,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics { contentDescription = label },
        placeholder = { AppText(placeholder) },
        placeholderText = placeholder,
        leadingIcon = { AppIcon(AppIcons.Search, contentDescription = null) },
        trailingIcon = if (query.text.isNotEmpty()) {
            {
                SmallPlainButton(
                    onClick = { query.setTextAndPlaceCursorAtEnd("") },
                    icon = Icons.Default.Close,
                    contentDescription = stringResource(R.string.clear),
                )
            }
        } else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch() },
        lineLimits = TextFieldLineLimits.SingleLine,
    )
}

/**
 * 「查找 → 替换」输入区：替换词 + 全部替换。
 *
 * 替换会把当前搜索词落成一条本书作用域的净化规则，因此需要已有搜索结果（才能确认命中与数量），
 * 且查找词与替换词不能相同；正则模式下先确认表达式能编译。
 */
@Composable
private fun SearchReplaceField(
    query: TextFieldState,
    replaceQuery: TextFieldState,
    state: SearchContentUiState,
    onReplaceAll: () -> Unit,
) {
    val queryText = query.text.toString()
    val replacement = replaceQuery.text.toString()
    val canReplace = !state.isSearching &&
        state.searchResults.isNotEmpty() &&
        queryText.isNotBlank() &&
        queryText == state.searchQuery &&
        replacement != queryText
    val label = stringResource(R.string.search_replace_with)
    val fieldHeight = denseFieldHeight()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppDenseTextField(
                state = replaceQuery,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = label },
                placeholder = { AppText(label) },
                placeholderText = label,
                leadingIcon = { AppIcon(Icons.Default.FindReplace, contentDescription = null) },
                trailingIcon = if (replacement.isNotEmpty()) {
                    {
                        SmallPlainButton(
                            onClick = { replaceQuery.setTextAndPlaceCursorAtEnd("") },
                            icon = Icons.Default.Close,
                            contentDescription = stringResource(R.string.clear),
                        )
                    }
                } else null,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            MediumOutlinedButton(
                onClick = onReplaceAll,
                modifier = Modifier.height(fieldHeight),
                enabled = canReplace,
                icon = Icons.Default.FindReplace,
                text = stringResource(R.string.search_replace_all),
            )
        }
        AppText(
            text = stringResource(R.string.search_replace_hint),
            style = LegadoTheme.typography.labelSmall,
            color = LegadoTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * `AppDenseTextField` 的实际最小高度（Miuix 45dp / Coui 52dp / 其余 48dp）。
 * 「替换」开关与「全部替换」按钮按它定高，和搜索/替换输入框保持同一行高。
 */
@Composable
private fun denseFieldHeight(): Dp = when (LegadoTheme.composeEngine) {
    ComposeEngine.Miuix -> 45.dp
    ComposeEngine.Coui -> 52.dp
    else -> 48.dp
}

@Composable
private fun SearchHistoryList(
    history: ImmutableList<SearchContentHistory>,
    onlyThisBook: Boolean,
    onHistoryClick: (SearchContentHistory) -> Unit,
    onDeleteHistory: (SearchContentHistory) -> Unit,
    onClearHistory: () -> Unit,
    onToggleScope: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveHorizontalPadding()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppText(
                modifier = Modifier.weight(1f),
                text = stringResource(R.string.search_history),
                style = LegadoTheme.typography.titleSmallEmphasized,
                color = LegadoTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SmallToggleButton(
                modifier = Modifier.heightIn(min = 48.dp),
                checked = onlyThisBook,
                onCheckedChange = { onToggleScope() },
                style = ToggleStyle.Tonal,
                iconChecked = Icons.Default.Book,
                icon = Icons.Default.CollectionsBookmark,
                text = stringResource(R.string.search_content_this_book)
            )
        }

        if (history.isEmpty()) {
            EmptyMessage(
                message = stringResource(R.string.search_content_no_history),
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentSize()
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
                items(history, key = { it.id }) { item ->
                    ListItem(
                        modifier = Modifier
                            .clickable { onHistoryClick(item) }
                            .animateItem(),
                        leadingContent = {
                            Icon(Icons.Default.History, contentDescription = null)
                        },
                        trailingContent = {
                            SmallPlainButton(
                                onClick = { onDeleteHistory(item) },
                                icon = Icons.Default.Close,
                                contentDescription = stringResource(R.string.delete)
                            )
                        },
                        colors = ListItemDefaults.colors(
                            containerColor = LegadoTheme.colorScheme.surface,
                            contentColor = LegadoTheme.colorScheme.onSurface
                        )
                    ) {
                        AppText(
                            text = item.query,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 16.dp)
                            .animateItem(),
                        contentAlignment = Alignment.Center
                    ) {
                        MediumOutlinedButton(
                            onClick = onClearHistory,
                            modifier = Modifier.fillMaxWidth(0.6f),
                            icon = Icons.Outlined.DeleteSweep,
                            text = stringResource(R.string.search_content_clear_history)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultItem(
    modifier: Modifier,
    result: SearchResult,
    isEInkMode: Boolean,
    isCurrentChapter: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor =
                LegadoTheme.colorScheme.surfaceContainer
        )
    ) {
        Box(modifier = Modifier.padding(16.dp)) {

            Column {
                AppText(
                    text = result.getTitleAnnotatedString(
                        accentColor = LegadoTheme.colorScheme.primary,
                        isEInkMode = isEInkMode,
                    ),
                    style = LegadoTheme.typography.titleSmall
                )

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(
                    color = LegadoTheme.colorScheme.surface
                )
                Spacer(modifier = Modifier.height(8.dp))

                AppText(
                    text = result.getContentAnnotatedString(
                        textColor = LegadoTheme.colorScheme.onSurface,
                        accentColor = LegadoTheme.colorScheme.primary,
                        backgroundColor = LegadoTheme.colorScheme.primaryContainer,
                        isEInkMode = isEInkMode,
                    ),
                    style = LegadoTheme.typography.bodyMedium
                )
            }

            Row(
                modifier = Modifier.align(Alignment.TopEnd),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {

                if (isCurrentChapter) {
                    TextCard(
                        text = stringResource(R.string.search_content_current_chapter),
                        backgroundColor = LegadoTheme.colorScheme.secondaryContainer,
                        contentColor = LegadoTheme.colorScheme.onSecondaryContainer,
                        cornerRadius = 8.dp,
                        horizontalPadding = 4.dp,
                        verticalPadding = 2.dp,
                    )
                }

                if (result.progressPercent > 0f) {
                    TextCard(
                        text = String.format("%.1f%%", result.progressPercent),
                        backgroundColor = LegadoTheme.colorScheme.secondaryContainer,
                        contentColor = LegadoTheme.colorScheme.onSecondaryContainer,
                        cornerRadius = 8.dp,
                        horizontalPadding = 4.dp,
                        verticalPadding = 2.dp,
                    )
                }
            }
        }
    }
}
