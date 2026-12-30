package io.legado.app.ui.book.manga

import android.content.Intent
import android.view.KeyEvent
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.core.net.toUri
import io.legado.app.data.entities.Book
import io.legado.app.domain.model.manga.MangaTranslationPage
import io.legado.app.feature.manga.translation.MangaTranslationIntent
import io.legado.app.feature.manga.translation.MangaTranslationSheet
import io.legado.app.feature.manga.translation.MangaTranslationStatus
import io.legado.app.feature.manga.translation.MangaTranslationViewModel
import kotlinx.collections.immutable.toImmutableList
import org.koin.androidx.compose.koinViewModel
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.HazeState
import io.legado.app.constant.BookType
import io.legado.app.model.SourceCallBack
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.ui.book.read.sheet.ReaderBookSheetRoute
import io.legado.app.ui.book.read.sheet.ReaderBookSheetTab
import io.legado.app.ui.main.AndroidPlatformCapabilities
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.readerSharedBounds
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.openUrl
import io.legado.app.utils.share
import io.legado.app.utils.takePersistablePermissionSafely
import io.legado.app.utils.toggleSystemBar
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MangaReaderRouteScreen(
    bookUrl: String?,
    inBookshelf: Boolean,
    chapterChanged: Boolean,
    openRequestId: Long,
    viewModel: MangaReaderViewModel,
    restoreSystemBarsVisible: Boolean,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    sharedCoverKey: String? = null,
    isTopRoute: Boolean = true,
    onFinish: (bookshelfChanged: Boolean) -> Boolean,
    onOpenBookInfo: (name: String, author: String, bookUrl: String) -> Unit,
    onOpenToc: (bookUrl: String, initialPage: Int) -> Unit,
    onOpenSourceLogin: (sourceUrl: String) -> Unit,
    onOpenSourceEdit: (sourceUrl: String) -> Unit,
    onOpenWebView: (
        title: String?,
        url: String,
        sourceOrigin: String?,
        sourceName: String?,
        sourceType: Int?,
    ) -> Unit,
    onOpenMangaTranslationSettings: () -> Unit = {},
) {
    val activity = LocalActivity.current as MainActivity
    val density = LocalDensity.current.density
    val platformCapabilities = remember(activity) { AndroidPlatformCapabilities(activity) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val bookDirectoryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            uri.takePersistablePermissionSafely(activity, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            viewModel.onIntent(MangaReaderIntent.Retry)
        }
    }
    val translationViewModel: MangaTranslationViewModel = koinViewModel(key = "manga-translation:$openRequestId")
    val translation by translationViewModel.uiState.collectAsStateWithLifecycle()
    var translationActive by remember(lifecycleOwner) { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            translationActive = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); translationViewModel.onIntent(MangaTranslationIntent.Deactivate) }
    }
    val currentTranslationPage = state.pages.getOrNull(state.footerItemIndex ?: state.currentItemIndex) as? MangaReaderItemUi.Page
    val sourceTranslationPages = state.pages.filterIsInstance<MangaReaderItemUi.Page>()
        .map { MangaTranslationPage(it.key, it.bookUrl, it.imageUrl, it.chapterSubject, state.settings.sourceOrigin, it.retryRevision) }
    val translationPages = state.pages.filterIsInstance<MangaReaderItemUi.Page>()
        .filter { it.chapterIndex == currentTranslationPage?.chapterIndex }
        .map { MangaTranslationPage(it.key, it.bookUrl, it.imageUrl, it.chapterSubject, state.settings.sourceOrigin, it.retryRevision) }
    val loadedTranslationPages = state.pages.filterIsInstance<MangaReaderItemUi.Page>()
        .filter { it.sourceReady || it.loadState == MangaPageLoadState.Ready }
        .map { MangaTranslationPage(it.key, it.bookUrl, it.imageUrl, it.chapterSubject, state.settings.sourceOrigin, it.retryRevision) }
    LaunchedEffect(translationViewModel, state.bookUrl, sourceTranslationPages, translationPages, loadedTranslationPages, currentTranslationPage?.key, isTopRoute, translationActive) {
        translationViewModel.onIntent(MangaTranslationIntent.Bind(state.bookUrl, translationPages, currentTranslationPage?.key, isTopRoute && translationActive,
            loadedPages = loadedTranslationPages, sourcePages = sourceTranslationPages))
    }
    val translatedState = state.copy(pages = state.pages.map { item ->
        if (item is MangaReaderItemUi.Page) {
            translation.images[item.key]?.let { result -> item.copy(translatedImageUrl = java.io.File(result.path).toUri().toString()) } ?: item
        } else item
    }.toImmutableList())
    val openTranslation = {
        viewModel.onIntent(MangaReaderIntent.HideMenu)
        translationViewModel.onIntent(MangaTranslationIntent.Open)
    }
    val currentIsTopRoute by rememberUpdatedState(isTopRoute)
    val hasModalOverlay = state.activeSheet != null || state.activeDialog != null || translation.open
    val currentHasModalOverlay by rememberUpdatedState(hasModalOverlay)
    val networkChangedListener = remember(activity) { NetworkChangedListener(activity) }

    LaunchedEffect(viewModel, bookUrl, inBookshelf, chapterChanged, openRequestId) {
        viewModel.onIntent(
            MangaReaderIntent.Initialize(bookUrl, inBookshelf, chapterChanged)
        )
    }

    var isDismissed by remember { mutableStateOf(false) }
    var bookshelfChangedResult by remember { mutableStateOf(false) }
    val dismissManga: () -> Boolean = {
        if (isDismissed) {
            true
        } else {
            // Finish already means that adding/discarding the book succeeded. UI state
            // may still contain the pre-add snapshot; it must not initiate another delete.
            onFinish(bookshelfChangedResult).also { popped ->
                if (popped) isDismissed = true
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collectLatest { effect ->
            val currentState = viewModel.uiState.value
            when (effect) {
                is MangaReaderEffect.Finish -> {
                    bookshelfChangedResult = effect.bookshelfChanged
                    dismissManga()
                }
                MangaReaderEffect.OpenBookInfo -> {
                    if (currentState.bookUrl.isNotEmpty()) {
                        onOpenBookInfo(
                            currentState.bookName,
                            currentState.bookAuthor,
                            currentState.bookUrl,
                        )
                    }
                }
                is MangaReaderEffect.OpenChapterUrl -> {
                    val chapterUrl = currentState.chapterUrl ?: return@collectLatest
                    if (effect.externalBrowser) activity.openUrl(chapterUrl)
                    else onOpenWebView(
                        currentState.chapterName,
                        chapterUrl,
                        currentState.sourceUrl,
                        currentState.sourceName,
                        currentState.sourceType,
                    )
                }
                is MangaReaderEffect.OpenSourceLogin -> onOpenSourceLogin(effect.sourceUrl)
                is MangaReaderEffect.OpenSourceEdit -> onOpenSourceEdit(effect.sourceUrl)
                is MangaReaderEffect.RunSourceCustomButton -> SourceCallBack.callBackBtn(
                    activity,
                    effect.event,
                    effect.source,
                    effect.book,
                    effect.chapter,
                    BookType.image,
                )
                is MangaReaderEffect.OpenPaymentUrl -> onOpenWebView(
                    activity.getString(io.legado.app.R.string.chapter_pay),
                    effect.url,
                    effect.sourceOrigin,
                    effect.sourceName,
                    effect.sourceType,
                )
                is MangaReaderEffect.SetWindowBrightness -> {
                    if (currentIsTopRoute) {
                        applyMangaWindowBrightness(activity, effect.auto, effect.brightness)
                    }
                }
                is MangaReaderEffect.ShareImage -> activity.share(
                    java.io.File(effect.filePath),
                    "image/jpeg"
                )

                is MangaReaderEffect.CopyImage -> {
                    val file = java.io.File(effect.filePath)
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        activity, io.legado.app.constant.AppConst.authority, file,
                    )
                    activity.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(
                            android.content.ClipData.newUri(activity.contentResolver, "manga", uri)
                        )
                }
            }
        }
    }

    // 进入漫画页前窗口的亮度，首次组合时记下，退出时恢复。
    val originalWindowBrightness = remember(activity) {
        activity.window.attributes.screenBrightness
    }
    // 进入漫画页/设置变化/回到前台时都按当前设置落一次亮度。只在设置变更的 Effect 里写，
    // 会让页面继承上一个页面留下的固定亮度：漫画页「跟随系统」时不再随系统亮度变化，
    // 手动亮度也不会在进入时生效。
    val mangaAutoBrightness = state.settings.autoBrightness
    val mangaBrightness = state.settings.brightness
    LaunchedEffect(activity, isTopRoute, mangaAutoBrightness, mangaBrightness) {
        if (isTopRoute) {
            applyMangaWindowBrightness(activity, mangaAutoBrightness, mangaBrightness)
        }
    }

    DisposableEffect(lifecycleOwner, viewModel, networkChangedListener) {
        var hasResumed = false
        fun resumeSession() {
            networkChangedListener.register()
            networkChangedListener.onNetworkChanged = {
                if (NetworkUtils.isAvailable()) {
                    viewModel.onIntent(MangaReaderIntent.NetworkAvailable)
                }
            }
            viewModel.onIntent(MangaReaderIntent.ResumeSession)
            if (hasResumed) viewModel.onIntent(MangaReaderIntent.ReloadContent)
            hasResumed = true
            if (currentIsTopRoute) {
                val settings = viewModel.uiState.value.settings
                applyMangaWindowBrightness(activity, settings.autoBrightness, settings.brightness)
            }
        }

        fun pauseSession() {
            viewModel.onIntent(MangaReaderIntent.PauseSession)
            networkChangedListener.unRegister()
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumeSession()
                Lifecycle.Event.ON_PAUSE -> pauseSession()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            resumeSession()
        }
        onDispose {
            pauseSession()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val currentRestoreSystemBarsVisible by rememberUpdatedState(restoreSystemBarsVisible)
    // 只按页面实例建一次：进入时记下原亮度，退出时恢复。不能把会变化的状态放进 key，
    // 否则 effect 重启会把漫画页自己设置的亮度当成「原亮度」记下来，退出后带给上一个页面。
    DisposableEffect(activity, viewModel) {
        val originalBrightness = originalWindowBrightness
        activity.activeMangaKeyHandler = fun(keyCode: Int): Boolean {
            if (!currentIsTopRoute) return false
            val settings = viewModel.uiState.value.settings
            return if (!settings.volumeKeyPage) false
            else {
                val direction = when (keyCode) {
                    KeyEvent.KEYCODE_VOLUME_UP -> if (settings.reverseVolumeKeyPage) 1 else -1
                    KeyEvent.KEYCODE_VOLUME_DOWN -> if (settings.reverseVolumeKeyPage) -1 else 1
                    else -> return false
                }
                viewModel.onIntent(MangaReaderIntent.PageStep(direction))
                true
            }
        }
        val viewTreeObserver = activity.window.decorView.viewTreeObserver
        val windowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            resolveMangaReaderSystemBarsVisible(
                isTopRoute = currentIsTopRoute,
                menuVisible = viewModel.uiState.value.menuVisible,
                hasModalOverlay = currentHasModalOverlay,
                hasWindowFocus = hasFocus,
            )?.let(activity::toggleSystemBar)
        }
        if (viewTreeObserver.isAlive) {
            viewTreeObserver.addOnWindowFocusChangeListener(windowFocusListener)
        }
        // 进入页面立即隐藏，随后由下面的 LaunchedEffect 按菜单/弹层状态校正。
        activity.toggleSystemBar(false)
        onDispose {
            val currentObserver = activity.window.decorView.viewTreeObserver
            if (currentObserver.isAlive) {
                currentObserver.removeOnWindowFocusChangeListener(windowFocusListener)
            }
            activity.activeMangaKeyHandler = null
            activity.window.attributes = activity.window.attributes.apply {
                screenBrightness = originalBrightness
            }
            activity.toggleSystemBar(currentRestoreSystemBarsVisible)
        }
    }

    // 系统栏可见性只有一个推导函数：状态变化（本 effect）与弹层关闭后宿主重获焦点
    // （OnWindowFocusChangeListener）都走它，避免多处 toggle 互相覆盖。
    LaunchedEffect(activity, isTopRoute, state.menuVisible, hasModalOverlay) {
        resolveMangaReaderSystemBarsVisible(
            isTopRoute = isTopRoute,
            menuVisible = state.menuVisible,
            hasModalOverlay = hasModalOverlay,
        )?.let(activity::toggleSystemBar)
    }

    val canHandleBack = isTopRoute

    // 漫画页同样是普通 nav3 目的地：转场是 `readerEntryMetadata` 的交叉淡入淡出，
    // 封面飞行交给共享元素 —— 整页被当成一块「只裁剪、不缩放」的面，从封面那一格长到满屏。
    val menuHazeState = remember { HazeState() }
    val useMenuHaze = state.settings.menuBottomBarBlur ||
            (!state.settings.menuBottomBarFloating &&
                    state.settings.menuBottomBarLiquidGlass &&
                    state.settingsCategory != null)
    // 漫画页同样是普通 nav3 目的地：转场走 `readerEntryMetadata`，封面飞行交给共享元素。
    MangaReaderScreen(
        state = translatedState,
        onIntent = viewModel::onIntent,
        onReselectBookDirectory = { bookDirectoryPicker.launch(null) },
        onOpenTranslation = openTranslation,
        onTranslatePage = if (!translation.loaded || translation.busy) null else { key, force ->
            (state.pages.firstOrNull { it.key == key } as? MangaReaderItemUi.Page)?.let { page ->
                translationViewModel.onIntent(MangaTranslationIntent.Translate(force = force, page = MangaTranslationPage(
                    page.key, page.bookUrl, page.imageUrl, page.chapterSubject, state.settings.sourceOrigin, page.retryRevision)))
            }
        },
        onRecomposePage = if (!translation.loaded || translation.busy || translation.settings.composition !in
            setOf(io.legado.app.domain.model.manga.MangaComposition.SMART, io.legado.app.domain.model.manga.MangaComposition.PATCH)) null else { key ->
            (state.pages.firstOrNull { it.key == key } as? MangaReaderItemUi.Page)?.let { page ->
                translationViewModel.onIntent(MangaTranslationIntent.Recompose(page = MangaTranslationPage(
                    page.key, page.bookUrl, page.imageUrl, page.chapterSubject, state.settings.sourceOrigin, page.retryRevision)))
            }
        },
        onClearTranslatedPage = if (!translation.loaded || translation.busy) null else { key ->
            sourceTranslationPages.firstOrNull { it.key == key }?.let { page ->
                translationViewModel.onIntent(MangaTranslationIntent.ClearPage(page))
            }
        },
        canRecomposePage = { key -> translation.images[key]?.canRecompose == true },
        hasTranslatedPage = { key -> translation.images.containsKey(key) },
        hazeState = if (useMenuHaze) menuHazeState else null,
        modifier = Modifier.readerSharedBounds(
            sharedTransitionScope,
            animatedVisibilityScope,
            sharedCoverKey,
            platformCapabilities.displayCornerRadiusPx,
            density,
        ),
        canHandleBack = canHandleBack,
        footerStatus = { if (isTopRoute) MangaTranslationStatus(
            translation, openTranslation,
            horizontalAlignment = if (state.settings.hideFooter || currentTranslationPage == null) Alignment.Start
                else when (state.settings.footerAlignment) {
                    1 -> Alignment.CenterHorizontally
                    2 -> Alignment.End
                    else -> Alignment.Start
                },
        ) },
    )
    if (isTopRoute) {
        MangaTranslationSheet(translation, onOpenGlobalSettings = {
            translationViewModel.onIntent(MangaTranslationIntent.Close)
            onOpenMangaTranslationSettings()
        }, onIntent = translationViewModel::onIntent)
    }
    if (state.activeSheet == MangaReaderSheet.Catalog && state.bookUrl.isNotEmpty()) {
        ReaderBookSheetRoute(
            show = true,
            bookUrl = state.bookUrl,
            book = Book(
                bookUrl = state.bookUrl,
                name = state.bookName,
                author = state.bookAuthor,
            ),
            initialTab = ReaderBookSheetTab.Toc,
            currentChapterIndex = state.pendingChapterIndex ?: state.chapterIndex,
            onDismissRequest = { viewModel.onIntent(MangaReaderIntent.DismissSheet) },
            onChapterClick = { chapterIndex, pageIndex ->
                viewModel.onIntent(MangaReaderIntent.DismissSheet)
                viewModel.onIntent(MangaReaderIntent.OpenChapter(chapterIndex, pageIndex))
            },
            onOpenFullBookInfo = {
                viewModel.onIntent(MangaReaderIntent.DismissSheet)
                onOpenBookInfo(state.bookName, state.bookAuthor, state.bookUrl)
            },
            onOpenFullToc = { page ->
                viewModel.onIntent(MangaReaderIntent.DismissSheet)
                onOpenToc(state.bookUrl, page)
            },
        )
    }
}

internal fun resolveMangaReaderSystemBarsVisible(
    isTopRoute: Boolean,
    menuVisible: Boolean,
    hasModalOverlay: Boolean,
    hasWindowFocus: Boolean = true,
): Boolean? {
    if (!isTopRoute || !hasWindowFocus || hasModalOverlay) return null
    return menuVisible
}

/**
 * 漫画页的窗口亮度：跟随系统用 BRIGHTNESS_OVERRIDE_NONE 交还给系统亮度，
 * 手动模式写 0..1 的固定比例。值没变时不重复赋值。
 */
private fun applyMangaWindowBrightness(activity: MainActivity, auto: Boolean, brightness: Int) {
    val target = if (auto) {
        WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    } else {
        (brightness / 255f).coerceIn(0f, 1f)
    }
    val lp = activity.window.attributes
    if (lp.screenBrightness != target) {
        lp.screenBrightness = target
        activity.window.attributes = lp
    }
}
