package io.github.otoha.mobile

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.AsmrOneClient
import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.Chapter
import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.IntroductionBlock
import io.github.otoha.core.LanguageEdition
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceId
import io.github.otoha.core.TranslationLanguage
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkLanguageEditions
import io.github.otoha.core.WorkSummary
import io.github.otoha.core.requestHeaders
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PANEL_DURATION_MS = 280
private const val PAGE_DURATION_MS = 220
private const val PAGE_INITIAL_ALPHA = 0.65f
private const val DETAIL_EXIT_SCALE = 0.9f
private const val PLAYER_SHEET_HEIGHT_FRACTION = 0.9f
private const val PLAYER_SEEK_STEP_MS = 5_000L
private const val LAZY_PLAYER_LIST_THRESHOLD = 16
private const val SLEEP_COUNTDOWN_TICK_MS = 15_000L
private const val WORK_GRID_COLUMNS = 2
private const val WORK_COVER_ASPECT_RATIO = 4f / 3f
private const val WORK_CARD_MEASUREMENT_TEXT = "Agあ声"
private const val WEEKLY_LIST_KEY = "tab-2-weekly"
private val HeaderCoverWidth = 112.dp
private val RecommendationCardWidth = 144.dp
private val WorkCardPadding = 12.dp
private val WorkCardRowSpacing = 4.dp
private val BadgeVerticalPadding = 4.dp
private val PanelSizeSpec = tween<IntSize>(PANEL_DURATION_MS, easing = FastOutSlowInEasing)
private val PanelFloatSpec = tween<Float>(PANEL_DURATION_MS, easing = FastOutSlowInEasing)
private val PageEntranceSpec = tween<Float>(PAGE_DURATION_MS, easing = FastOutSlowInEasing)
private val SleepMenuOptions = listOf(
    SleepOption.OFF to "关闭定时",
    SleepOption.MINUTES_15 to "15 分钟",
    SleepOption.MINUTES_30 to "30 分钟",
    SleepOption.MINUTES_60 to "60 分钟",
    SleepOption.TRACK_END to "播完当前音轨停止",
    SleepOption.WORK_END to "播完当前作品停止",
)

private val ReleaseOrderOptions = listOf(
    null to "默认排序",
    ReleaseOrder.DESCENDING to "发售时间 · 由新到旧",
    ReleaseOrder.ASCENDING to "发售时间 · 由旧到新",
)

private val RepeatMenuOptions = listOf(
    PlaybackRepeatMode.OFF to "顺序播放",
    PlaybackRepeatMode.ONE to "单曲循环",
    PlaybackRepeatMode.ALL to "列表循环",
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val reports = (application as OtohaApplication).crashReports
        val previousReport = reports.readLatest()
        setContent {
            var crashReport by remember { mutableStateOf(previousReport) }
            val preferences by (application as OtohaApplication).store.data.collectAsStateWithLifecycle()
            OtohaTheme(preferences.themeMode) {
                val report = crashReport
                if (report != null) CrashRecoveryScreen(report) {
                    reports.clear().also { cleared -> if (cleared) crashReport = null }
                } else OtohaApp()
            }
        }
    }
}

@Composable
internal fun OtohaApp(vm: MainViewModel = viewModel()) {
    CompositionLocalProvider(
        LocalWorkMetadataLoader provides vm::loadWorkMetadata,
        LocalWorkReleaseDateLoader provides vm::loadWorkReleaseDate,
        LocalWorkMetadataClosed provides vm::applyCachedSeries,
    ) {
        OtohaAppContent(vm)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OtohaAppContent(vm: MainViewModel) {
    SubtitleOverlayPermissionObserver(vm.store)
    val state by vm.state.collectAsStateWithLifecycle()
    val personal by vm.store.data.collectAsStateWithLifecycle()
    val autoBackup by (application as OtohaApplication).autoBackup.state.collectAsStateWithLifecycle()
    val followCheck by vm.followCheck.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val incognito by vm.store.incognito.collectAsStateWithLifecycle()
    val playbackShell by vm.player.shellState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val recordMotion = remember { PlayerSheetMotion() }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var linkOpen by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchDraft by rememberSaveable { mutableStateOf("") }
    // Grid positions survive disposal after the cover transition finishes.
    val catalogGridState = key(state.catalogSelection, state.catalog.page) {
        rememberLazyGridState()
    }
    val searchGridStates = SourceId.entries.associateWith { source ->
        val order = state.search.releaseOrder.takeIf { source == SourceId.ASMR_ONE }
        key(source, state.search.keyword, order, state.search.pages[source]?.page) { rememberLazyGridState() }
    }
    var favoriteOrder by rememberSaveable { mutableStateOf<ReleaseOrder?>(null) }
    var playlistOrder by rememberSaveable { mutableStateOf<ReleaseOrder?>(null) }
    var recentOrder by rememberSaveable { mutableStateOf<ReleaseOrder?>(null) }
    var librarySection by rememberSaveable { mutableStateOf(LibrarySection.FAVORITES) }
    var selectedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectLibrarySection: (LibrarySection) -> Unit = {
        librarySection = it
        if (it != LibrarySection.PLAYLISTS) selectedPlaylistId = null
    }
    var selectedListeningDayKey by rememberSaveable { mutableStateOf<String?>(null) }
    var weeklyListeningOpen by rememberSaveable { mutableStateOf(false) }
    val closeListeningStats: () -> Unit = {
        selectedListeningDayKey = null
        weeklyListeningOpen = false
    }
    var playlistTarget by remember { mutableStateOf<WorkSummary?>(null) }
    val today = rememberLocalDate()
    val selectedListeningDay = remember(selectedListeningDayKey, today) {
        selectedListeningDayKey?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.takeIf { it <= today }
    }
    val selectedPlaylist = remember(personal.playlists, selectedPlaylistId) {
        personal.playlists.firstOrNull { it.id == selectedPlaylistId }
    }
    val favoriteKeys = remember(personal.favorites) {
        personal.favorites.mapTo(hashSetOf()) { it.ref.key }
    }
    val visibleFavorites = remember(personal.favorites, personal.showRestricted, state.catalog, state.detail) {
        personal.favorites.filter(vm::visible).map(vm::withKnownSeries)
    }
    val visibleRecent = remember(personal.recent, personal.showRestricted, state.catalog, state.detail) {
        personal.recent.filter(vm::visible).map(vm::withKnownSeries)
    }
    val visiblePlaylistWorks = remember(selectedPlaylist, personal.showRestricted, state.catalog, state.detail) {
        selectedPlaylist?.works?.filter(vm::visible)?.map(vm::withKnownSeries).orEmpty()
    }
    val followedFacets = remember(personal.follows) { personal.follows.map { it.facet } }
    val followedFacetKeys = remember(followedFacets) { followedFacets.mapTo(mutableSetOf(), FacetValue::key) }
    val calendarUpdates = remember(personal.followUpdates, personal.calendarBookmarks, personal.showRestricted) {
        personal.calendarUpdates()
    }
    val uriHandler = LocalUriHandler.current
    val openFollowUpdate: (FollowUpdate) -> Unit = { update ->
        val opened = when (update) {
            is FollowUpdate.Source -> {
                vm.open(update.work)
                true
            }
            is FollowUpdate.Dlsite -> try {
                uriHandler.openUri(update.dlsite.url)
                true
            } catch (_: ActivityNotFoundException) {
                vm.message("未找到可打开 DLsite 链接的应用")
                false
            } catch (_: IllegalArgumentException) {
                vm.message("DLsite 作品链接无效")
                false
            }
        }
        if (opened) vm.acknowledgeFollowUpdates(listOf(update))
    }
    val favoritesGridState = key(favoriteOrder) { rememberLazyGridState() }
    val playlistGridState = key(selectedPlaylistId, playlistOrder) { rememberLazyGridState() }
    val recentGridState = key(recentOrder) { rememberLazyGridState() }
    val snackbar = remember { SnackbarHostState() }
    val detail = state.detail
    val inDetail = detail != null || state.detailLoading
    val listStates = rememberSaveableStateHolder()
    val listKey = when {
        searchOpen -> "search"
        tab == 1 && librarySection == LibrarySection.PLAYLISTS -> "tab-1-playlists-${selectedPlaylist?.id.orEmpty()}"
        tab == 1 && librarySection == LibrarySection.FOLLOWS -> "tab-1-follows"
        tab == 2 && weeklyListeningOpen -> WEEKLY_LIST_KEY
        tab == 2 && selectedListeningDay != null -> "tab-2-day-$selectedListeningDay"
        else -> "tab-$tab"
    }
    var closingDetail by remember { mutableStateOf<WorkDetail?>(null) }
    val displayedDetail = detail ?: closingDetail?.takeIf { vm.visible(it.summary) }
    val translation = displayedDetail?.let { rememberDetailTranslation(it, personal.translationLanguage) }
    val isDetailDismissing = !inDetail && closingDetail != null
    val inPlaylistDetail = tab == 1 && !inDetail && !searchOpen &&
        librarySection == LibrarySection.PLAYLISTS && selectedPlaylist != null
    val inListeningStats = tab == 2 && !inDetail && !searchOpen && (weeklyListeningOpen || selectedListeningDay != null)
    val navigateBack: () -> Unit = {
        if (inDetail) {
            closingDetail = detail
            vm.closeDetail()
        } else if (!isDetailDismissing) {
            if (searchOpen) searchOpen = false
            else if (inPlaylistDetail) selectedPlaylistId = null
            else if (inListeningStats) closeListeningStats()
        }
    }
    val showRecommendations = tab == 0 && !searchOpen && !incognito && state.pendingFacet == null &&
        state.filters.isEmpty && state.category == "allages"
    val active = playbackShell.work?.takeIf(vm::visible)
    var hasRenderedInitialPage by remember { mutableStateOf(false) }
    val pageMotion = remember(searchOpen, tab, inListeningStats) {
        Animatable(if (hasRenderedInitialPage) 0f else 1f)
    }

    LaunchedEffect(vm) {
        if (vm.store.consumeCorruptionNotice()) {
            vm.message("检测到本地数据异常，已备份旧文件并重置相关记录")
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.message(null) }
    }
    LaunchedEffect(vm, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                vm.checkFollowUpdates()
                delay(FOLLOW_CHECK_INTERVAL_MS)
            }
        }
    }
    LaunchedEffect(pageMotion) {
        if (hasRenderedInitialPage) {
            pageMotion.animateTo(1f, PageEntranceSpec)
        } else {
            hasRenderedInitialPage = true
        }
    }
    LaunchedEffect(inDetail) {
        if (inDetail) closingDetail = null
    }
    LaunchedEffect(selectedPlaylistId, personal.playlists) {
        if (selectedPlaylistId != null && personal.playlists.none { it.id == selectedPlaylistId }) {
            selectedPlaylistId = null
        }
    }
    BackHandler(inDetail || searchOpen || isDetailDismissing || inPlaylistDetail || inListeningStats, onBack = navigateBack)

    Scaffold(
        modifier = Modifier.otohaBackdrop(),
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            Column {
            TopAppBar(title = {
                Column {
                    Text(when {
                        inDetail -> "作品详情"
                        searchOpen -> "全局搜索"
                        tab == CALENDAR_TAB -> "发售日历"
                        else -> "Otoha"
                    }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!inDetail && !searchOpen && incognito) {
                        Text("无痕聆听中", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }, navigationIcon = {
                if (inDetail || searchOpen) {
                    OtohaTextButton(onClick = navigateBack, label = "‹ 返回")
                }
            }, actions = {
                if (detail != null && translation != null) {
                    val app = LocalContext.current.otohaApplication
                    DetailTranslationAction(
                        translation = translation,
                        translate = app.translator::translate,
                        onMessage = vm::message,
                    )
                }
                if (!inDetail && !searchOpen) {
                    OtohaTextButton(onClick = { searchOpen = true }, label = "全局搜索")
                    if (tab == 0) OtohaTextButton(onClick = { linkOpen = true }, label = "打开链接")
                }
            },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                ),
            )
            if (!playbackShell.connected && playbackShell.error != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("播放器连接失败", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                OtohaTextButton(onClick = vm.player::retryConnection, label = "重新连接")
            }
            }
        },
        bottomBar = {
            Column {
                AnimatedVisibility(
                    visible = active != null,
                    enter = expandVertically(PanelSizeSpec, expandFrom = Alignment.Bottom) +
                        fadeIn(PanelFloatSpec),
                    // Hide a newly restricted work immediately.
                    exit = ExitTransition.None,
                ) {
                    if (active != null) {
                        val miniPlayback by vm.player.state.collectAsStateWithLifecycle()
                        MiniPlayer(
                            miniPlayback,
                            work = active,
                            recordMotion = recordMotion,
                            onOpenDetail = { vm.open(active) },
                            onOpenPlayer = { playerOpen = true },
                            onToggle = vm.player::toggle,
                            positionMsFlow = vm.player.positionMs,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                OtohaNavigationBar(
                    selectedTab = tab.takeUnless { inDetail || searchOpen },
                    calendarUpdateCount = calendarUpdates.size,
                ) { index ->
                    vm.closeDetail()
                    searchOpen = false
                    if (index == 2 && tab == 2) closeListeningStats()
                    tab = index
                }
            }
        }, snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val pageModifier = Modifier.fillMaxSize().graphicsLayer {
            val progress = pageMotion.value
            alpha = PAGE_INITIAL_ALPHA + (1f - PAGE_INITIAL_ALPHA) * progress
            translationY = 8.dp.toPx() * (1f - progress)
        }
        val listContent: @Composable () -> Unit = {
            if (showRecommendations) {
                DisposableEffect(vm) {
                    vm.setRecommendationsVisible(true)
                    onDispose { vm.setRecommendationsVisible(false) }
                }
            }
            val highlights = rememberLibraryHighlights(librarySection)
            val libraryHeader: @Composable () -> Unit = {
                LibrarySectionHeader(
                    selected = librarySection,
                    playlistCount = personal.playlists.size,
                    onSelect = selectLibrarySection,
                    highlights = highlights,
                )
            }
            listStates.SaveableStateProvider(listKey) {
                Box(pageModifier) {
                    when {
                        searchOpen -> SearchScreen(state.search, searchGridStates.getValue(state.search.source),
                            personal.showRestricted, searchDraft, { searchDraft = it }, vm::search, vm::selectSearchSource,
                            vm::loadSearchPage, vm::open, { searchOpen = false; tab = 3 }, vm::selectSearchReleaseOrder,
                            searchHistory = personal.searchHistory,
                            onRemoveHistory = vm.store::removeSearchQuery,
                            onClearHistory = vm.store::clearSearchHistory)
                        tab == 0 -> {
                            val selection = state.catalogSelection
                            val key = selection.key
                            val displayedPage = state.catalog.page
                            val recommendations = remember(showRecommendations, state.recommendations, personal.showRestricted) {
                                if (showRecommendations) state.recommendations.filter(vm::visible) else emptyList()
                            }
                            CatalogScreen(state, catalogGridState, personal.showRestricted, vm::selectSource, vm::selectCategory,
                                vm::open, { vm.loadCatalogPage(key, it) },
                                { vm.openFacetPicker(selection.source, it) }, vm::removeFacet, vm::clearFacets, { tab = 3 },
                                recommendations = recommendations, onReleaseOrder = vm::selectReleaseOrder,
                                onRetryMissingWorks = { vm.retryMissingWorks(key, displayedPage) },
                                followActions = {
                                    FollowFacetActions(selection.localFacets, followedFacetKeys, vm::setFollowed)
                                },
                            )
                        }
                        tab == 1 -> {
                            when {
                                librarySection == LibrarySection.FAVORITES -> LocalWorks(
                                    title = "收藏",
                                    works = visibleFavorites,
                                    empty = "把喜欢的作品留在这里",
                                    gridState = favoritesGridState,
                                    onOpen = vm::open,
                                    order = favoriteOrder,
                                    onReleaseOrder = { favoriteOrder = it },
                                    topBar = libraryHeader,
                                )
                                librarySection == LibrarySection.FOLLOWS -> FollowedCreatorsScreen(
                                    follows = followedFacets,
                                    onOpenFacet = {
                                        vm.browseFollow(it)
                                        tab = 0
                                    },
                                    onUnfollow = { vm.setFollowed(it, false) },
                                    header = libraryHeader,
                                )
                                selectedPlaylist != null -> {
                                    PlaylistDetailScreen(
                                        playlist = selectedPlaylist,
                                        visibleWorks = visiblePlaylistWorks,
                                        hiddenCount = selectedPlaylist.works.size - visiblePlaylistWorks.size,
                                        gridState = playlistGridState,
                                        order = playlistOrder,
                                        onReleaseOrder = { playlistOrder = it },
                                        onBack = { selectedPlaylistId = null },
                                        onOpenWork = vm::open,
                                        onMoveWork = { workKey, delta ->
                                            vm.store.moveWorkInPlaylist(selectedPlaylist.id, workKey, delta)
                                        },
                                        onRemoveWork = { workKey ->
                                            vm.store.removeWorkFromPlaylist(selectedPlaylist.id, workKey)
                                        },
                                        onRenamePlaylist = { name ->
                                            runCatching { vm.store.renamePlaylist(selectedPlaylist.id, name) }
                                                .onFailure { vm.message(it.message ?: "重命名失败") }
                                        },
                                        onDeletePlaylist = {
                                            vm.store.deletePlaylist(selectedPlaylist.id)
                                            selectedPlaylistId = null
                                            vm.message("已删除播放列表“${selectedPlaylist.name}”")
                                        },
                                        onDisplaySettings = { tab = 3 },
                                        existingPlaylistNames = personal.playlists
                                            .filterNot { it.id == selectedPlaylist.id }
                                            .map { it.name },
                                    )
                                }
                                else -> PlaylistsOverviewScreen(
                                    playlists = personal.playlists,
                                    showRestricted = personal.showRestricted,
                                    visible = vm::visible,
                                    withKnownSeries = vm::withKnownSeries,
                                    onSelectPlaylist = { id -> selectedPlaylistId = id },
                                    onCreatePlaylist = { name ->
                                        runCatching { vm.store.createPlaylist(name) }
                                            .onSuccess { created -> selectedPlaylistId = created.id }
                                            .onFailure { vm.message(it.message ?: "创建失败") }
                                    },
                                    onRenamePlaylist = { playlist, name ->
                                        runCatching { vm.store.renamePlaylist(playlist.id, name) }
                                            .onFailure { vm.message(it.message ?: "重命名失败") }
                                    },
                                    onDeletePlaylist = { playlist ->
                                        vm.store.deletePlaylist(playlist.id)
                                        vm.message("已删除播放列表“${playlist.name}”")
                                    },
                                    onDisplaySettings = { tab = 3 },
                                    header = libraryHeader,
                                )
                            }
                        }
                        tab == 2 && weeklyListeningOpen -> WeeklyListeningScreen(
                            history = personal,
                            today = today,
                            onBack = closeListeningStats,
                            onDisplaySettings = { tab = 3 },
                        )
                        tab == 2 -> {
                            if (selectedListeningDay != null) {
                                ListeningDayScreen(
                                    date = selectedListeningDay,
                                    today = today,
                                    history = personal,
                                    onSelectDate = { selectedListeningDayKey = it.toString() },
                                    onBack = closeListeningStats,
                                    onOpenWork = vm::open,
                                    onDisplaySettings = { tab = 3 },
                                    withKnownSeries = vm::withKnownSeries,
                                )
                            } else {
                                LocalWorks("最近收听", visibleRecent, "开始播放后会在这里留下记录",
                                    recentGridState, vm::open, recentOrder, { recentOrder = it },
                                    leading = {
                                        personal.snapshot?.takeIf { vm.visible(it.work) }?.let { snapshot ->
                                            val shape = RoundedCornerShape(18.dp)
                                            Card(
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = shape,
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                                border = MaterialTheme.colorScheme.panelBorder,
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Cover(snapshot.work, Modifier.width(76.dp).aspectRatio(WORK_COVER_ASPECT_RATIO))
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                                    ) {
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Text(
                                                                "接着听",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.primary,
                                                            )
                                                            WorkRatingBadge(snapshot.work.rating)
                                                        }
                                                        ScrollingTitle(
                                                            snapshot.work.title,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                        )
                                                        val trackTitle = snapshot.tracks.getOrNull(snapshot.index)?.title
                                                            ?.takeIf(String::isNotBlank)
                                                        val position = time(snapshot.positionMs)
                                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            if (trackTitle != null) {
                                                                CopyableTrackTitle(
                                                                    trackTitle,
                                                                    Modifier.weight(1f, fill = false),
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                )
                                                            }
                                                            Text(
                                                                if (trackTitle == null) position else "· $position",
                                                                style = MaterialTheme.typography.bodySmall,
                                                            )
                                                        }
                                                    }
                                                    OtohaButton(
                                                        enabled = (playbackShell.connected || playbackShell.error == null) && !state.restoring,
                                                        onClick = { vm.restore(snapshot); playerOpen = true },
                                                        label = if (state.restoring) "正在刷新…" else "恢复播放",
                                                    )
                                                }
                                            }
                                        }
                                        ListeningActivityChart(
                                            personal,
                                            today = today,
                                            onOpenWork = vm::open,
                                            onOpenDay = { selectedListeningDayKey = it.toString() },
                                            onOpenWeek = {
                                                listStates.removeState(WEEKLY_LIST_KEY)
                                                weeklyListeningOpen = true
                                            },
                                            onDisplaySettings = { tab = 3 },
                                        )
                                    })
                            }
                        }
                        tab == CALENDAR_TAB -> ReleaseCalendarScreen(
                            catalog = vm.calendar,
                            personal = personal,
                            unreadCount = calendarUpdates.size,
                            onBookmark = vm::setCalendarBookmarked,
                            onMessage = vm::message,
                        ) {
                            CalendarUpdatesScreen(
                                follows = followedFacets,
                                updates = calendarUpdates,
                                check = followCheck,
                                hasBookmarks = personal.calendarBookmarks.any {
                                    !it.released && it.visible(personal.showRestricted)
                                },
                                onCheck = { vm.checkFollowUpdates(force = true) },
                                onOpenUpdate = openFollowUpdate,
                                onAcknowledgeUpdate = { vm.acknowledgeFollowUpdates(listOf(it)) },
                                onAcknowledgeAll = { vm.acknowledgeFollowUpdates(calendarUpdates) },
                                onManageFollows = {
                                    selectLibrarySection(LibrarySection.FOLLOWS)
                                    tab = 1
                                },
                            )
                        }
                        else -> SettingsScreen(personal.showRestricted, incognito, vm::setRestricted, vm.store::setIncognito,
                            onClear = vm.store::clearHistory, currentMirror = personal.asmrOneApiBaseUrl,
                            onMirror = vm::setAsmrOneMirror, clearingCoverCache = state.clearingCoverCache,
                            onClearCoverCache = vm::clearCoverCache, themeMode = personal.themeMode,
                            onTheme = vm.store::setThemeMode,
                            onTranslationLanguage = vm.store::setTranslationLanguage,
                            personalData = personal,
                            onImportData = { imported ->
                                vm.store.importPersonalData(imported)
                                vm.message("个人数据已导入")
                            },
                            onMessage = vm::message,
                            autoBackup = autoBackup,
                            onAutoBackupEnabled = { enabled ->
                                val manager = (application as OtohaApplication).autoBackup
                                manager.setEnabled(enabled)
                                if (enabled) vm.viewModelScope.launch { manager.backupNow() }
                            },
                            onAutoBackupFolder = { uri ->
                                val manager = (application as OtohaApplication).autoBackup
                                manager.setFolder(uri)
                                manager.setEnabled(true)
                                vm.viewModelScope.launch {
                                    vm.message(
                                        if (manager.backupNow(force = true)) "自动备份已开启，首次备份完成"
                                        else "备份文件夹已选择，首次备份失败，请看设置里的提示")
                                }
                            },
                            onAutoBackupNow = {
                                val manager = (application as OtohaApplication).autoBackup
                                vm.viewModelScope.launch {
                                    vm.message(
                                        if (manager.backupNow(force = true)) "备份完成"
                                        else "备份失败，请看设置里的提示")
                                }
                            })
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(padding).clipToBounds()) {
            WorkPageTransition(
                inDetail = inDetail,
                dismissing = isDetailDismissing,
                onDismissed = { closingDetail = null },
                list = listContent,
            ) { selectedWork ->
                val loadingRef = state.loadingDetailRef
                if (loadingRef != null) {
                    Column(Modifier.fillMaxSize().padding(20.dp)) {
                        selectedWork?.takeIf { it.ref.key == loadingRef.key && vm.visible(it) }?.let { work ->
                            WorkCoverHeader(work) {
                                ScrollingTitle(work.title, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                        Loading("正在读取作品与曲目…")
                    }
                } else if (displayedDetail != null) {
                    Box(Modifier.fillMaxSize().otohaBackdrop()) {
                        DetailScreen(
                            displayedDetail,
                            favorite = displayedDetail.summary.ref.key in favoriteKeys,
                            connected = playbackShell.connected || playbackShell.error == null,
                            onFavorite = { vm.store.toggleFavorite(displayedDetail.summary) },
                            onFacet = {
                                vm.selectDetailFacet(displayedDetail.summary, it)
                                searchOpen = false
                                tab = 0
                            },
                            onPlay = { vm.play(displayedDetail, it); playerOpen = true },
                            playlistCount = personal.playlists.count { playlist ->
                                playlist.works.any { it.ref.key == displayedDetail.summary.ref.key }
                            },
                            onAddToPlaylist = { playlistTarget = displayedDetail.summary },
                            switchingEditionKey = state.switchingEditionRef?.key,
                            onSelectEdition = vm::selectEdition,
                            translatedNames = translation?.displayNames.orEmpty(),
                            followCredits = {
                                FollowCreditsButton(displayedDetail.summary.facets, followedFacetKeys, vm::setFollowed)
                            },
                            savedProgress = personal.workProgress[displayedDetail.summary.ref.key],
                            onResumeProgress = { progress ->
                                val targetTrack = displayedDetail.tracks.singleOrNull {
                                    it.id == progress.trackId && it.directory == progress.directory
                                }
                                if (targetTrack != null) {
                                    vm.play(displayedDetail, targetTrack, progress.positionMs, progress.speed)
                                    playerOpen = true
                                }
                            },
                        )
                    }
                }
            }
            InAppSubtitleOverlay(
                visible = personal.subtitleOverlayMode == SubtitleOverlayMode.IN_APP && !playerOpen && active != null,
            )
        }
    }
    if (playerOpen && active != null) {
        val sheetPlayback by vm.player.state.collectAsStateWithLifecycle()
        val sleepTimer by vm.store.sleepTimer.collectAsStateWithLifecycle()
        val playerSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { playerOpen = false },
            // Keep the sheet anchor stable as the queue and chapters expand.
            modifier = Modifier.fillMaxHeight(PLAYER_SHEET_HEIGHT_FRACTION)
                .then(recordMotion.sheetModifier(playerSheetState)),
            sheetState = playerSheetState,
        ) {
            PlayerScreen(
                state = sheetPlayback,
                recordMotion = recordMotion,
                work = active,
                player = vm.player,
                incognito = incognito,
                sleepTimer = sleepTimer,
                onSleep = vm.player::setSleepTimer,
                retrying = state.restoring,
                onRetry = vm::retryPlayback,
                favorite = active.ref.key in favoriteKeys,
                onFavorite = { vm.store.toggleFavorite(active) },
                onOpenDetail = {
                    playerOpen = false
                    vm.open(active)
                },
                onFacet = { facet ->
                    playerOpen = false
                    vm.selectPlayerFacet(active, facet)
                    searchOpen = false
                    tab = 0
                },
                playlistCount = personal.playlists.count { playlist ->
                    playlist.works.any { it.ref.key == active.ref.key }
                },
                onAddToPlaylist = { playlistTarget = active },
                modifier = Modifier.padding(horizontal = 24.dp),
                positionMsFlow = vm.player.positionMs,
            )
        }
    }
    if (linkOpen) LinkDialog(onDismiss = { linkOpen = false }, onOpen = { vm.openLink(it); linkOpen = false })
    playlistTarget?.let { target ->
        AddToPlaylistSheet(
            work = target,
            playlists = personal.playlists,
            onTogglePlaylist = { playlistId -> vm.store.toggleWorkInPlaylist(playlistId, target) },
            onCreatePlaylistWithWork = { name ->
                runCatching { vm.store.createPlaylist(name, initialWork = target) }
                    .onSuccess { created -> vm.message("已加入新列表“${created.name}”") }
                    .onFailure { vm.message(it.message ?: "创建失败") }
            },
            onDismiss = { playlistTarget = null },
        )
    }
    state.facetPicker?.let { picker ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        var isClosing by remember { mutableStateOf(false) }
        fun applyAfterClosing(apply: () -> Unit) {
            if (isClosing) return
            isClosing = true
            scope.launch {
                try {
                    sheetState.hide()
                    if (!sheetState.isVisible) {
                        apply()
                        tab = 0
                    }
                } finally {
                    isClosing = false
                }
            }
        }
        ModalBottomSheet(onDismissRequest = vm::closeFacetPicker, sheetState = sheetState) {
            FacetPickerScreen(
                picker = picker,
                selected = state.filters,
                onSelect = { facet -> applyAfterClosing { vm.selectFacet(facet) } },
                onReload = { if (!isClosing) vm.openFacetPicker(picker.source, picker.kind, reload = true) },
                onApplyTags = if (picker.kind == FacetKind.TAG) {
                    { tags -> applyAfterClosing { vm.selectTags(picker.source, tags) } }
                } else null,
            )
        }
    }
}

/** Keeps the detail composed while its controlled return animation runs. */
@Composable
internal fun WorkDetailTransition(
    visible: Boolean,
    dismissing: Boolean,
    onDismissed: () -> Unit,
    content: @Composable AnimatedVisibilityScope.() -> Unit,
) {
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = visible
    val hasExited = !visibility.currentState && visibility.isIdle
    LaunchedEffect(dismissing, hasExited) {
        if (dismissing && hasExited) onDismissed()
    }
    AnimatedVisibility(
        visibleState = visibility,
        enter = fadeIn(PageEntranceSpec),
        exit = if (dismissing) {
            scaleOut(PanelFloatSpec, targetScale = DETAIL_EXIT_SCALE) + fadeOut(PanelFloatSpec)
        } else {
            ExitTransition.None
        },
    ) {
        Box(if (dismissing) Modifier.blockExitingPage() else Modifier) {
            this@AnimatedVisibility.content()
        }
    }
}

/** Blocks touch and accessibility on an outgoing page. */
internal fun Modifier.blockExitingPage(): Modifier =
    clearAndSetSemantics { hideFromAccessibility() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

@Composable
internal fun CatalogScreen(
    state: MainUi, gridState: LazyGridState, restricted: Boolean,
    onSource: (SourceId) -> Unit, onCategory: (String) -> Unit,
    onOpen: (WorkSummary) -> Unit,
    onPage: (Int) -> Unit,
    onPickFacet: (FacetKind) -> Unit, onRemoveFacet: (FacetValue) -> Unit, onClearFacets: () -> Unit,
    onDisplaySettings: () -> Unit,
    recommendations: List<WorkSummary>, onReleaseOrder: (ReleaseOrder?) -> Unit,
    onRetryMissingWorks: () -> Unit,
    followActions: (@Composable () -> Unit)? = null,
) {
    val selectedSeries = state.filters.values.firstOrNull { it.kind == FacetKind.SERIES }
    val visibleFacets = state.catalogSelection.visibleFacets
    val emptyMessage = when {
        state.pendingFacet != null -> "此音源无法确定与「${state.pendingFacet.name}」对应的${state.pendingFacet.kind.title()}"
        visibleFacets.isEmpty() -> "音源暂未返回作品"
        else -> "本页没有符合当前条件的作品"
    }
    PagedWorkList(state.catalog, gridState, restricted, onPage, onDisplaySettings,
        emptyMessage,
        state.source.other(), onSource,
        prepareVisible = WorkLanguageEditions::mergeCatalogWorks,
        workItems = { workGridItems(it, onOpen, selectedSeries) }) {
        fullWidthItem {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceId.entries.forEach { source ->
                        OtohaFilterChip(
                            selected = state.source == source,
                            onClick = { onSource(source) },
                            label = source.displayName(),
                        )
                    }
                }
                OtohaTextButton(
                    onClick = { onPage(state.catalog.page.coerceAtLeast(1)) },
                    label = "刷新",
                    enabled = !state.catalog.loading,
                )
            }
        }
        fullWidthItem {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FacetKind.entries.forEach { kind ->
                    OtohaFilterChip(
                        selected = visibleFacets.any { it.kind == kind },
                        onClick = { onPickFacet(kind) },
                        enabled = state.pendingFacet == null || !state.catalog.loading,
                        label = kind.title(),
                    )
                }
            }
        }
        if (visibleFacets.isNotEmpty()) fullWidthItem {
            Column {
                val wave = rememberTagWave()
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(visibleFacets, key = { _, value -> value.key }) { index, value ->
                        val press = rememberButtonPress()
                        InputChip(
                            selected = true,
                            onClick = { onRemoveFacet(value) },
                            modifier = Modifier.animateItem().widthIn(max = 240.dp)
                                .floatingTag(wave, index).chipPress(press),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            label = { ButtonLabel("${value.kind.title()}：${value.name}", maxLines = 1) },
                            trailingIcon = { Text("×") },
                            interactionSource = press.interactionSource,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OtohaTextButton(onClick = onClearFacets, label = "清空筛选")
                }
                followActions?.invoke()
            }
        }
        if (state.source == SourceId.ASMR18 && visibleFacets.isEmpty()) fullWidthItem {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val categories = if (restricted) listOf("allages" to "全年龄", "boys" to "男性向", "girls" to "女性向")
                    else listOf("allages" to "全年龄")
                categories.forEach { (id, title) ->
                    OtohaFilterChip(selected = state.category == id, onClick = { onCategory(id) }, label = title)
                }
            }
        }
        if (recommendations.isNotEmpty()) {
            item(key = "recommendations", span = { GridItemSpan(maxLineSpan) }) {
                RecommendationStrip(recommendations, onOpen)
            }
        }
        item(key = "catalog-work-list", span = { GridItemSpan(maxLineSpan) }) {
            WorkListHeading(
                title = "作品列表", order = state.releaseOrder,
                onReleaseOrder = onReleaseOrder.takeIf { state.source == SourceId.ASMR_ONE },
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        val failureMessage = state.catalog.seriesRetry?.let { "本页有 ${it.failedWorkNumbers.size} 部系列作品加载失败" }
            ?: state.catalog.filterRetry?.let { "本页有 ${it.failedWorks.size} 部作品未能完成筛选" }
        if (failureMessage != null) {
            fullWidthItem {
                Column {
                    Text(failureMessage, style = MaterialTheme.typography.bodyMedium)
                    OtohaTextButton(onClick = onRetryMissingWorks, label = "重试失败作品",
                        enabled = !state.catalog.loading)
                }
            }
        }
    }
}

/** Shows personalized recommendations with the provider identified on each card. */
@Composable
internal fun RecommendationStrip(works: List<WorkSummary>, onOpen: (WorkSummary) -> Unit) {
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    // A sample spanning the usual scripts accounts for fallback font metrics.
    val cardHeight = remember(typography.titleSmall, typography.labelSmall, typography.bodySmall, density) {
        val titleHeight = textMeasurer.measure(
            WORK_CARD_MEASUREMENT_TEXT,
            style = typography.titleSmall,
            maxLines = 1,
        ).size.height
        val metaHeight = textMeasurer.measure(
            WORK_CARD_MEASUREMENT_TEXT,
            style = typography.labelSmall,
            maxLines = 1,
        ).size.height
        val actorHeight = textMeasurer.measure(
            WORK_CARD_MEASUREMENT_TEXT,
            style = typography.bodySmall,
            maxLines = 1,
        ).size.height
        val textHeight = with(density) {
            (titleHeight + metaHeight * 2 + actorHeight).toDp()
        }
        // Reserve space for the title, rating, credits, and cast on every card.
        RecommendationCardWidth / WORK_COVER_ASPECT_RATIO +
            textHeight + (WorkCardPadding + BadgeVerticalPadding) * 2 + WorkCardRowSpacing * 3
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "猜你喜欢",
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(works, key = { it.ref.key }) { work ->
                WorkCard(
                    work = work,
                    modifier = Modifier.size(width = RecommendationCardWidth, height = cardHeight),
                    showSource = true,
                    origin = WorkCardOrigin.RECOMMENDATION,
                ) { onOpen(work) }
            }
        }
    }
}

@Composable
private fun SearchScreen(
    search: SearchUi, gridState: LazyGridState, restricted: Boolean, draft: String, onDraft: (String) -> Unit,
    onSearch: (String) -> Unit, onSource: (SourceId) -> Unit,
    onPage: (SourceId, Int) -> Unit, onOpen: (WorkSummary) -> Unit, onDisplaySettings: () -> Unit,
    onReleaseOrder: (ReleaseOrder?) -> Unit,
    searchHistory: List<String> = emptyList(),
    onRemoveHistory: (String) -> Unit = {},
    onClearHistory: () -> Unit = {},
) {
    val source = search.source
    val order = search.releaseOrder.takeIf { source == SourceId.ASMR_ONE }
    // A mirror change invalidates the old page while search may be hidden.
    if (search.keyword.isNotEmpty() && source !in search.pages) {
        LaunchedEffect(search.keyword, source) { onPage(source, 1) }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
            SearchQueryField(draft, onDraft, onSearch)
            SearchSourceSelector(search, restricted, source, onSource)
            if (search.keyword.isNotEmpty()) {
                WorkListHeading(
                    title = "“${search.keyword}”的搜索结果", order = order,
                    onReleaseOrder = onReleaseOrder.takeIf { source == SourceId.ASMR_ONE },
                    // Keep the results level when the sort button disappears.
                    modifier = Modifier.heightIn(min = 48.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        if (search.keyword.isEmpty()) {
            if (searchHistory.isEmpty()) {
                Box(Modifier.padding(horizontal = 20.dp)) { EmptyState("输入关键词搜索作品") }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "最近搜索",
                            Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        OtohaTextButton(onClick = onClearHistory, label = "清空")
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        searchHistory.forEach { query ->
                            InputChip(
                                selected = false,
                                onClick = {
                                    onDraft(query)
                                    onSearch(query)
                                },
                                shape = RoundedCornerShape(50),
                                label = { ButtonLabel(query, maxLines = 1) },
                                trailingIcon = {
                                    Text(
                                        "×",
                                        modifier = Modifier.clickable(onClickLabel = "删除“$query”") {
                                            onRemoveHistory(query)
                                        }.padding(horizontal = 4.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        } else {
            PagedWorkList(search.pages[source] ?: CatalogUi(), gridState, restricted, { onPage(source, it) },
                onDisplaySettings, "此音源未找到相关作品", source.other(), onSource,
                prepareVisible = WorkLanguageEditions::mergeCatalogWorks,
                workItems = { individualWorkItems(it, onOpen) })
        }
    }
}

@Composable
private fun PagedWorkList(
    catalog: CatalogUi, gridState: LazyGridState, restricted: Boolean,
    onPage: (Int) -> Unit,
    onDisplaySettings: () -> Unit, emptyMessage: String,
    otherSource: SourceId, onSource: (SourceId) -> Unit,
    workItems: LazyGridScope.(List<WorkSummary>) -> Unit,
    prepareVisible: (List<WorkSummary>) -> List<WorkSummary> = { it },
    header: LazyGridScope.() -> Unit = {},
) {
    val visibility = remember(catalog.works, restricted) { CatalogVisibility.from(catalog.works, restricted) }
    val preparedVisible = remember(visibility.visible, prepareVisible) { prepareVisible(visibility.visible) }
    Column(Modifier.fillMaxSize()) {
        WorkGrid(gridState, Modifier.weight(1f)) {
            header()
            if (visibility.visible.isNotEmpty() && visibility.hiddenCount > 0) fullWidthItem {
                Column {
                    Text("本页显示 ${visibility.visible.size} 件 · 按分级设置隐藏 ${visibility.hiddenCount} 件",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                    OtohaTextButton(onClick = onDisplaySettings, label = "调整分级显示设置")
                }
            }
            workItems(preparedVisible)
            val showEmptyState = visibility.visible.isEmpty() && (!catalog.hasMissingWorks || visibility.hiddenCount > 0)
            if (catalog.page > 0 && showEmptyState) fullWidthItem {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val hidden = visibility.hiddenCount
                    Text(if (hidden > 0) "本页没有可显示的作品" else emptyMessage,
                        style = MaterialTheme.typography.titleMedium)
                    if (hidden > 0) {
                        Text("分级设置隐藏了本页的 $hidden 件作品。",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
                    }
                    if (catalog.hasMore) {
                        OtohaButton(
                            onClick = { onPage(catalog.page + 1) },
                            label = "查看下一页",
                            enabled = catalog.canLoad(catalog.page + 1),
                        )
                    }
                    OtohaTextButton(onClick = { onSource(otherSource) }, label = "查看 ${otherSource.displayName()}")
                    if (hidden > 0) OtohaTextButton(onClick = onDisplaySettings, label = "调整分级显示设置")
                }
            }
            if (catalog.page == 0) catalog.request?.let { request ->
                fullWidthItem { PageLoadStatus(request, onPage) }
            }
        }
        if (catalog.page > 0) {
            catalog.request?.let { PageLoadStatus(it, onPage) }
            WorkPageControls(catalog, gridState, onPage)
        }
    }
}

@Composable
private fun WorkPageControls(catalog: CatalogUi, gridState: LazyGridState, onPage: (Int) -> Unit) {
    var pageJumpOpen by remember(gridState, catalog.page) { mutableStateOf(false) }
    HorizontalDivider()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            OtohaTextButton(
                onClick = { onPage(catalog.page - 1) },
                label = "上一页",
                enabled = catalog.canLoad(catalog.page - 1),
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            OtohaTextButton(
                onClick = { pageJumpOpen = true },
                label = "第 ${catalog.page} 页",
                modifier = Modifier.semantics { stateDescription = "点击输入页码" },
                enabled = !catalog.loading,
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            OtohaTextButton(
                onClick = { onPage(catalog.page + 1) },
                label = "下一页",
                enabled = catalog.canLoad(catalog.page + 1),
            )
        }
    }
    if (pageJumpOpen) {
        PageJumpDialog(
            catalog = catalog,
            onDismiss = { pageJumpOpen = false },
            onJump = { target ->
                pageJumpOpen = false
                onPage(target)
            },
        )
    }
}

/** Lets the user enter a page within the known bounds of the list. */
@Composable
internal fun PageJumpDialog(catalog: CatalogUi, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val target = input.trim().toIntOrNull()
    val jumpTarget = target?.takeIf(catalog::canJumpTo)
    val lastPage = catalog.lastPage
    val error = when {
        input.isBlank() -> null
        target == null || target < 1 -> "请输入大于 0 的整数"
        target == catalog.page -> "当前已在第 ${catalog.page} 页"
        lastPage != null && target > lastPage -> "最后一页是第 $lastPage 页"
        else -> null
    }
    val submit: () -> Unit = { jumpTarget?.let(onJump) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("跳转到指定页") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("页码") },
                isError = error != null,
                supportingText = if (error != null) { { Text(error) } } else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                singleLine = true,
            )
        },
        confirmButton = {
            OtohaTextButton(onClick = submit, label = "跳转", enabled = jumpTarget != null)
        },
        dismissButton = { OtohaTextButton(onClick = onDismiss, label = "取消") },
    )
}

private fun SourceId.other(): SourceId = when (this) {
    SourceId.ASMR_ONE -> SourceId.ASMR18
    SourceId.ASMR18 -> SourceId.ASMR_ONE
}

internal fun SourceId.displayName(): String = when (this) {
    SourceId.ASMR_ONE -> "ASMR.one"
    SourceId.ASMR18 -> "ASMR18"
}

@Composable
private fun PageLoadStatus(request: CatalogUi.Request, onPage: (Int) -> Unit) {
    if (request.error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else ErrorCard("第 ${request.page} 页加载失败 · ${request.error}") { onPage(request.page) }
}

@Composable
internal fun WorkCard(
    work: WorkSummary,
    modifier: Modifier = Modifier,
    showSource: Boolean = false,
    origin: WorkCardOrigin = WorkCardOrigin.GRID,
    onClick: () -> Unit,
) {
    val selectCover = LocalSelectCover.current
    var showMetadata by remember(work.ref) { mutableStateOf(false) }
    var attempt by remember(work.ref) { mutableIntStateOf(0) }
    val needsCast = work.ref.source == SourceId.ASMR18 && work.actors.isEmpty()
    val metadata = rememberWorkMetadata(work, needed = needsCast || showMetadata, attempt = attempt)
    val releaseDate = rememberWorkReleaseDate(work)
    val press = rememberButtonPress()
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.fillMaxWidth(), propagateMinConstraints = true) {
        Card(
            modifier = Modifier.fillMaxWidth().then(press.modifier)
                .frostedCardBorder(18.dp)
                .combinedClickable(
                    interactionSource = press.interactionSource,
                    indication = ripple(),
                    role = Role.Button,
                    onClickLabel = "打开作品详情",
                    onLongClickLabel = "查看作品资料",
                    onLongClick = { showMetadata = true },
                    onClick = {
                        selectCover?.invoke(work, origin)
                        onClick()
                    },
                ),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.frostedSurface),
            shape = shape,
        ) {
            WorkCardContent(work, showSource, releaseDate, metadata, origin)
        }
        if (showMetadata) {
            WorkMetadataBubble(work, releaseDate, metadata, onRetry = { attempt++ }, onDismiss = { showMetadata = false })
        }
    }
}

@Composable
private fun WorkCardContent(
    work: WorkSummary,
    showSource: Boolean,
    releaseDate: String,
    metadata: WorkMetadataResult?,
    origin: WorkCardOrigin,
) {
    Box(Modifier.fillMaxWidth().aspectRatio(WORK_COVER_ASPECT_RATIO)) {
        Cover(work, Modifier.fillMaxSize().workCoverMotion(work, origin))
        if (releaseDate.isNotBlank()) {
            PlayerBadge(
                text = releaseDate,
                containerColor = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            )
        }
    }
    Column(Modifier.padding(WorkCardPadding), verticalArrangement = Arrangement.spacedBy(WorkCardRowSpacing)) {
        ScrollingTitle(work.title, style = MaterialTheme.typography.titleSmall)
        val ratingLabel = PlayerInfo.ratingLabel(work.rating)
        val editionCount = work.languageEditions.size
        if (ratingLabel != null || editionCount >= 2) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkRatingBadge(work.rating)
                if (editionCount >= 2) {
                    PlayerBadge(
                        text = "$editionCount 语言",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }
        if (work.ref.source == SourceId.ASMR18) {
            Asmr18CardCredits(work, showSource, metadata)
            return@Column
        }
        val source = work.ref.source.takeIf { showSource }?.displayName().orEmpty()
        val credit = listOf(source, work.workNumber, work.circle)
            .filter(String::isNotBlank)
            .joinToString(" · ")
        if (credit.isNotEmpty()) {
            Text(
                credit,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (work.actors.isNotEmpty()) {
            Text(
                work.actors.joinToString(" / "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Builds the artwork request with the headers required by the work's source. */
@Composable
internal fun rememberCoverRequest(work: WorkSummary, exactSize: Boolean = false): ImageRequest {
    val context = LocalContext.current
    return remember(context, work.ref.source, work.coverUrl, exactSize) {
        ImageRequest.Builder(context)
            .data(work.coverUrl)
            .precision(if (exactSize) Precision.EXACT else Precision.INEXACT)
            .apply { work.ref.source.requestHeaders().forEach { (name, value) -> addHeader(name, value) } }
            .build()
    }
}

/** Displays a work's artwork with a musical note as its placeholder. */
@Composable
internal fun Cover(
    work: WorkSummary,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    onArtwork: ((Painter) -> Unit)? = null,
) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "♪",
            modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        if (work.coverUrl.isNotBlank()) {
            AsyncImage(
                model = rememberCoverRequest(work),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                onSuccess = { onArtwork?.invoke(it.painter) },
            )
        }
    }
}

/** Pairs the work's cover with the title and metadata in detail headers. */
@Composable
internal fun WorkCoverHeader(work: WorkSummary, content: @Composable ColumnScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(
            work = work,
            modifier = Modifier.width(HeaderCoverWidth).aspectRatio(WORK_COVER_ASPECT_RATIO)
                .workCoverMotion(work)
                .semantics {
                    role = Role.Image
                    contentDescription = if (work.coverUrl.isBlank()) "暂无作品封面" else "作品封面"
                },
            contentScale = ContentScale.Fit,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
internal fun DetailScreen(
    detail: WorkDetail,
    favorite: Boolean,
    connected: Boolean,
    onFavorite: () -> Unit,
    onFacet: (FacetValue) -> Unit,
    onPlay: (AudioTrack) -> Unit,
    playlistCount: Int = 0,
    onAddToPlaylist: (() -> Unit)? = null,
    switchingEditionKey: String? = null,
    onSelectEdition: (LanguageEdition) -> Unit = {},
    followCredits: (@Composable () -> Unit)? = null,
    savedProgress: WorkProgress? = null,
    onResumeProgress: ((WorkProgress) -> Unit)? = null,
    translatedNames: Map<String, String> = emptyMap(),
    fetchIntroduction: suspend (WorkSummary) -> List<IntroductionBlock> =
        LocalContext.current.otohaApplication.http::getWorkIntroduction,
) {
    fun displayName(original: String): String = translatedNames[original] ?: original

    val work = detail.summary
    val number = AsmrOneParser.canonicalWorkNumber(work.workNumber)
    var expanded by rememberSaveable(work.ref.key, number) { mutableStateOf(false) }
    var introduction by remember(work.ref.key, number) {
        mutableStateOf<IntroductionState>(
            if (detail.introduction.isEmpty()) IntroductionState.Loading
            else IntroductionState.Loaded(detail.introduction),
        )
    }
    if (expanded && introduction == IntroductionState.Loading) {
        LaunchedEffect(work.ref.key, number) {
            introduction = loadWorkIntroduction(work, fetchIntroduction)
        }
    }

    val tracksByDirectory = remember(detail.tracks) { detail.tracks.groupBy { it.directory } }
    val hasSingleChapterQueue = remember(detail.tracks) { detail.hasSingleChapterQueue() }
    val matchedProgress = remember(savedProgress, detail.tracks) {
        savedProgress?.takeIf { it.positionMs > 0L }?.let { progress ->
            detail.tracks.singleOrNull { it.id == progress.trackId && it.directory == progress.directory }
                ?.let { track -> track to progress }
        }
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            WorkCoverHeader(detail.summary) {
                val workNumber = detail.summary.workNumber
                if (workNumber.isNotBlank()) {
                    CopyMenuAnchor(text = workNumber) { openCopyMenu ->
                        Text(
                            workNumber,
                            modifier = Modifier.copyMenuOnLongPress(openCopyMenu),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                ScrollingTitle(
                    displayName(detail.summary.title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                WorkRatingBadge(detail.summary.rating)
                val releaseDate = rememberWorkReleaseDate(detail.summary)
                if (releaseDate.isNotBlank()) {
                    Text("发售日 $releaseDate", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary)
                }
                val circle = detail.summary.facets.firstOrNull { it.kind == FacetKind.CIRCLE }
                if (circle != null || detail.summary.circle.isNotBlank()) {
                    WorkFacetChip(
                        label = circle?.name ?: detail.summary.circle,
                        modifier = Modifier.floatingTag(rememberTagWave(), 0),
                        onClick = circle?.let { facet -> { onFacet(facet) } },
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OtohaOutlinedButton(
                        onClick = onFavorite,
                        label = if (favorite) "♥ 已收藏" else "♡ 收藏",
                        modifier = Modifier.favoriteMotion(detail.summary.ref.key, favorite = favorite),
                    )
                    if (onAddToPlaylist != null) {
                        val playlistLabel = if (playlistCount > 0) "☷ 已入 $playlistCount 个列表" else "+ 加入列表"
                        OtohaOutlinedButton(onClick = onAddToPlaylist, label = playlistLabel)
                    }
                }
                DlsiteProductButton(detail.summary)
            }
        }
        if (detail.summary.languageEditions.size >= 2) {
            item(key = "language-editions") {
                DetailLanguageEditions(
                    currentRefKey = detail.summary.ref.key,
                    editions = detail.summary.languageEditions,
                    switchingEditionKey = switchingEditionKey,
                    onSelectEdition = onSelectEdition,
                )
            }
        }
        item {
            DetailFacetChips(
                facets = detail.summary.facets.filter { it.kind == FacetKind.ACTOR },
                labels = detail.summary.actors,
                onFacet = onFacet,
            )
            followCredits?.invoke()
            DetailFacetChips(
                facets = PlayerInfo.tagFacets(detail.summary),
                labels = PlayerInfo.tagLabels(detail.summary),
                onFacet = onFacet,
                series = detail.summary.series,
            )
        }
        if (number.isNotEmpty()) {
            workIntroduction(
                workNumber = number,
                expanded = expanded,
                state = introduction,
                onToggle = { expanded = !expanded },
                onRetry = { introduction = IntroductionState.Loading },
            )
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            if (hasSingleChapterQueue) {
                Text("章节曲目", style = MaterialTheme.typography.titleMedium)
                Text("从所选章节开始顺序播放", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        if (matchedProgress != null && onResumeProgress != null) {
            item(key = "resume-progress") {
                val (track, progress) = matchedProgress
                Card(
                    modifier = Modifier.fillMaxWidth().frostedCardBorder(16.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "继续收听",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            ScrollingTitle(displayName(track.title), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "上次听到 ${time(progress.positionMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OtohaButton(
                            onClick = { onResumeProgress(progress) },
                            label = "继续",
                            enabled = connected,
                        )
                    }
                }
            }
        }
        tracksByDirectory.forEach { (directory, tracks) ->
            val sourceTitle = tracks.first().detailSourceTitle(detail.summary.ref.source)
            if (!hasSingleChapterQueue) {
                item(key = "folder:$directory") {
                    val heading = Modifier.padding(top = 10.dp).semantics { heading() }
                    val style = MaterialTheme.typography.labelLarge
                    val color = MaterialTheme.colorScheme.primary
                    if (sourceTitle != null) {
                        CopyMenuAnchor(text = sourceTitle) { openCopyMenu ->
                            ScrollingTitle(
                                displayName(sourceTitle),
                                modifier = heading.copyMenuOnLongPress(openCopyMenu),
                                style = style,
                                color = color,
                            )
                        }
                    } else {
                        val folder = directory.joinToString(" / ", transform = ::displayName)
                        Text(folder.ifBlank { "作品音轨" }, heading, style = style, color = color)
                    }
                }
            }
            items(tracks, key = { "track:${it.id}" }) { track ->
                val title = if (track.clipStartMs == null && track.title == sourceTitle) {
                    "整轨播放"
                } else {
                    displayName(track.title)
                }
                val playTrack = if (connected) ({ onPlay(track) }) else null
                val resumePositionMs = matchedProgress?.second?.positionMs?.takeIf { matchedProgress.first == track }
                DetailTrackButton(track, title = title, onPlay = playTrack, resumePositionMs = resumePositionMs)
            }
        }
        if (detail.tracks.isEmpty()) item { EmptyState("此作品暂无可播放的音轨") }
    }
}

@Composable
private fun DetailTrackButton(
    track: AudioTrack,
    title: String,
    onPlay: (() -> Unit)?,
    resumePositionMs: Long? = null,
) {
    val press = rememberButtonPress()
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.frostedSurface)
    val cardColors = if (onPlay == null) {
        colors.copy(containerColor = colors.disabledContainerColor, contentColor = colors.disabledContentColor)
    } else {
        colors
    }
    CopyMenuAnchor(text = track.title) { openCopyMenu ->
        val actions = if (onPlay == null) {
            Modifier.copyMenuOnLongPress(openCopyMenu)
        } else {
            Modifier.combinedClickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClick = onPlay,
                onLongClick = openCopyMenu,
                onLongClickLabel = OPEN_COPY_MENU_LABEL,
            )
        }
        val trackShape = RoundedCornerShape(12.dp)
        Card(
            modifier = press.modifier.then(
                if (onPlay != null) Modifier.frostedCardBorder(12.dp) else Modifier,
            ),
            shape = trackShape,
            colors = cardColors,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().then(actions).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("▷", Modifier.width(28.dp), color = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ScrollingTitle(title, style = MaterialTheme.typography.bodyMedium)
                    val metadata = listOfNotNull(
                        track.durationMs.takeIf { it > 0 }?.let(::time),
                        "HLS".takeIf { track.isHls },
                        track.chapters.takeIf { it.isNotEmpty() }?.let { "${it.size} 个章节" },
                        resumePositionMs?.takeIf { it > 0L }?.let { "上次听到 ${time(it)}" },
                    )
                    Text(
                        metadata.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailLanguageEditions(
    currentRefKey: String,
    editions: List<LanguageEdition>,
    switchingEditionKey: String?,
    onSelectEdition: (LanguageEdition) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "语言",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        editions.forEach { edition ->
            val isCurrent = edition.ref.key == currentRefKey
            val isSwitching = edition.ref.key == switchingEditionKey
            OtohaFilterChip(
                selected = isCurrent,
                onClick = { if (!isCurrent && switchingEditionKey == null) onSelectEdition(edition) },
                label = if (isSwitching) "${edition.label}…" else edition.label,
                enabled = switchingEditionKey == null || isCurrent || isSwitching,
            )
        }
    }
}

@Composable
private fun DetailFacetChips(
    facets: List<FacetValue>,
    labels: List<String>,
    onFacet: (FacetValue) -> Unit,
    series: FacetValue? = null,
) {
    if (series == null && facets.isEmpty() && labels.isEmpty()) return
    val facetNames = facets.mapTo(mutableSetOf()) { it.name }
    val wave = rememberTagWave()
    val modifier = Modifier.widthIn(max = 240.dp)
    val firstFacet = if (series == null) 0 else 1
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (series != null) {
            WorkFacetChip(
                label = "系列 · ${series.name}",
                modifier = Modifier.floatingTag(wave, 0),
                copyText = series.name,
                onClick = { onFacet(series) },
            )
        }
        facets.forEachIndexed { index, facet ->
            WorkFacetChip(
                label = facet.name,
                modifier = modifier.floatingTag(wave, firstFacet + index),
                onClick = { onFacet(facet) },
            )
        }
        labels.filterNot(facetNames::contains).forEachIndexed { index, label ->
            WorkFacetChip(label = label, modifier = modifier.floatingTag(wave, firstFacet + facets.size + index))
        }
    }
}

/** Keeps the visible calendar current across midnight and device time zone changes. */
@Composable
private fun rememberLocalDate(): LocalDate {
    val context = LocalContext.current
    var date by remember { mutableStateOf(LocalDate.now()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                date = LocalDate.now()
            }
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        date = LocalDate.now()
        onDispose { context.unregisterReceiver(receiver) }
    }
    return date
}

/** Sorts and paginates favorites and recent works independently. */
@Composable
internal fun LocalWorks(title: String, works: List<WorkSummary>, empty: String,
    gridState: LazyGridState, onOpen: (WorkSummary) -> Unit,
    order: ReleaseOrder?, onReleaseOrder: (ReleaseOrder?) -> Unit,
    topBar: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null) {
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    val filteredWorks = remember(works, filterQuery) {
        val needle = filterQuery.trim()
        if (needle.isEmpty()) works else works.filter { work ->
            work.title.contains(needle, ignoreCase = true) ||
                work.workNumber.contains(needle, ignoreCase = true) ||
                work.circle.contains(needle, ignoreCase = true) ||
                work.actors.any { it.contains(needle, ignoreCase = true) } ||
                work.tags.any { it.contains(needle, ignoreCase = true) } ||
                work.facets.any { it.name.contains(needle, ignoreCase = true) }
        }
    }
    val orderedWorks = remember(filteredWorks, order) { filteredWorks.sortedByReleaseDate(order) }
    var requestedPage by rememberSaveable(order, filterQuery) { mutableIntStateOf(1) }
    val catalog = orderedWorks.localPage(requestedPage, AsmrOneClient.CATALOG_PAGE_SIZE)
    val onPage: (Int) -> Unit = { page ->
        requestedPage = page
        gridState.requestScrollToItem(0)
    }
    val currentPage = catalog.page.coerceAtLeast(1)
    if (currentPage != requestedPage) {
        LaunchedEffect(currentPage) { onPage(currentPage) }
    }
    Column(Modifier.fillMaxSize()) {
        WorkGrid(gridState, Modifier.weight(1f)) {
            if (topBar != null) fullWidthItem { topBar() }
            fullWidthItem {
                WorkListHeading(
                    title = title,
                    order = order,
                    onReleaseOrder = onReleaseOrder,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                    trailingAction = if (works.isNotEmpty()) {
                        {
                            OtohaTextButton(
                                onClick = {
                                    filterOpen = !filterOpen
                                    if (!filterOpen) filterQuery = ""
                                },
                                label = if (filterOpen) "收起" else "筛选",
                            )
                        }
                    } else null,
                )
            }
            if (filterOpen && works.isNotEmpty()) fullWidthItem {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("筛选标题、RJ 号、社团或声优") },
                    trailingIcon = if (filterQuery.isNotEmpty()) {
                        { OtohaTextButton(onClick = { filterQuery = "" }, label = "清空") }
                    } else null,
                    singleLine = true,
                )
            }
            if (leading != null) fullWidthItem {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { leading() }
            }
            individualWorkItems(catalog.works, onOpen)
            if (works.isEmpty()) {
                fullWidthItem { EmptyState(empty) }
            } else if (filteredWorks.isEmpty()) {
                fullWidthItem { EmptyState("没有符合“${filterQuery.trim()}”的作品") }
            }
        }
        if (catalog.page > 0) {
            WorkPageControls(catalog, gridState, onPage)
        }
    }
}

/** Shows the active order alongside the list it controls. */
@Composable
internal fun WorkListHeading(
    title: String, order: ReleaseOrder?, onReleaseOrder: ((ReleaseOrder?) -> Unit)?,
    modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = style,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailingAction?.invoke()
        if (onReleaseOrder != null) {
            OptionMenu(
                label = ReleaseOrderOptions.first { it.first == order }.second,
                description = "作品排序",
                selected = order,
                options = ReleaseOrderOptions,
                onSelect = onReleaseOrder,
            )
        }
    }
}

/** Places work cards in two equally wide columns. */
@Composable
internal fun WorkGrid(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    content: LazyGridScope.() -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(WORK_GRID_COLUMNS),
        modifier = modifier.fillMaxWidth(),
        state = state,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Keeps headings and status rows above or below the work cards. */
internal fun LazyGridScope.fullWidthItem(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun SettingsScreen(
    restricted: Boolean,
    incognito: Boolean,
    onRestricted: (Boolean) -> Unit,
    onIncognito: (Boolean) -> Unit,
    onClear: () -> Unit,
    currentMirror: String,
    onMirror: (String) -> Unit,
    clearingCoverCache: Boolean,
    onClearCoverCache: () -> Unit,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    onTranslationLanguage: (TranslationLanguage) -> Unit,
    personalData: PersonalData = PersonalData(),
    onImportData: (PersonalData) -> Unit = {},
    onMessage: (String) -> Unit = {},
    autoBackup: AutoBackupState = AutoBackupState(),
    onAutoBackupEnabled: (Boolean) -> Unit = {},
    onAutoBackupFolder: (android.net.Uri) -> Unit = {},
    onAutoBackupNow: () -> Unit = {},
) {
    var clearOpen by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<PersonalData?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var diagnosticMessage by remember { mutableStateOf<String?>(null) }
    var mirrorDraft by rememberSaveable(currentMirror) { mutableStateOf(currentMirror) }
    val mirrorProblem = runCatching { MirrorSettings.normalize(mirrorDraft) }.exceptionOrNull()?.message
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val encoded = PersonalDataBackupCodec.encode(personalData)
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(encoded.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    } ?: throw IOException("无法写入目标文件")
                }
            }
            onMessage(result.fold(onSuccess = { "备份已导出" }, onFailure = { "导出失败：${it.message ?: "请重试"}" }))
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                        val buffer = ByteArray(8192)
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            total += read
                            require(total <= MAX_BACKUP_BYTES) { "备份文件过大" }
                            out.write(buffer, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    } ?: throw IOException("无法读取所选文件")
                    PersonalDataBackupCodec.decode(raw)
                }
            }
            result.onSuccess { pendingImport = it }
                .onFailure { onMessage(it.message ?: "导入失败，请确认备份文件格式") }
        }
    }
    val backupFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) onAutoBackupFolder(uri)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("聆听偏好", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        AppUpdateSettings()
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("外观", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.SYSTEM to "跟随系统", ThemeMode.LIGHT to "浅色", ThemeMode.DARK to "深色").forEach { (mode, title) ->
                    OtohaFilterChip(selected = themeMode == mode, onClick = { onTheme(mode) }, label = title)
                }
            }
        }
        HorizontalDivider()
        TranslationSettings(personalData.translationLanguage, onTranslationLanguage)
        HorizontalDivider()
        SettingSwitch("显示受限和未分级作品", "作用于所有页面与推荐内容", restricted, onRestricted)
        HorizontalDivider()
        SettingSwitch(
            "无痕聆听",
            "暂停记录历史、时长、进度与标签，并隐藏推荐",
            incognito,
            onIncognito,
        )
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("ASMR.one 网络镜像", style = MaterialTheme.typography.titleMedium)
            Text("当前：${currentMirror.ifBlank { "自动切换镜像" }}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OtohaFilterChip(selected = mirrorDraft.isBlank(), onClick = { mirrorDraft = "" }, label = "自动")
                AsmrOneClient.DEFAULT_MIRRORS.forEach { mirror ->
                    OtohaFilterChip(
                        selected = mirrorDraft.trimEnd('/') == mirror,
                        onClick = { mirrorDraft = mirror },
                        label = mirror.removePrefix("https://"),
                    )
                }
            }
            OutlinedTextField(value = mirrorDraft, onValueChange = { mirrorDraft = it },
                label = { Text("HTTPS API 地址") }, placeholder = { Text("留空使用自动切换") },
                isError = mirrorProblem != null, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = mirrorProblem?.let { err -> { Text(err) } })
            OtohaOutlinedButton(
                onClick = { onMirror(mirrorDraft) },
                label = "应用镜像",
                enabled = mirrorProblem == null && MirrorSettings.normalize(mirrorDraft) != currentMirror,
            )
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("个人数据", style = MaterialTheme.typography.titleMedium)
            PersonalDataExportSettings(personalData, onMessage)
            Text(
                "如需在应用内恢复数据和设置，请使用「导出备份」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OtohaOutlinedButton(
                    onClick = { exportLauncher.launch("otoha-backup-${LocalDate.now()}.json") },
                    label = "导出备份",
                )
                OtohaOutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    label = "导入备份",
                )
                OtohaOutlinedButton(onClick = { clearOpen = true }, label = "清除收听记录")
            }
            SettingSwitch(
                "自动备份",
                "数据变化后自动写入所选文件夹，卸载应用也不会丢；保留最近 7 天的每日备份",
                autoBackup.enabled,
                onAutoBackupEnabled,
            )
            Text(
                when {
                    autoBackup.folderUri == null -> "尚未选择备份文件夹"
                    autoBackup.lastError != null -> "上次备份失败：${autoBackup.lastError}"
                    autoBackup.lastBackupMs > 0L -> "备份文件夹：${autoBackup.folderName ?: "已选择"} · 上次备份 " +
                        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                            .withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(autoBackup.lastBackupMs))
                    else -> "备份文件夹：${autoBackup.folderName ?: "已选择"} · 尚未备份"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OtohaOutlinedButton(
                    onClick = { backupFolderLauncher.launch(null) },
                    label = if (autoBackup.folderUri == null) "选择备份文件夹" else "更换备份文件夹",
                )
                OtohaOutlinedButton(
                    onClick = onAutoBackupNow,
                    label = "立即备份",
                    enabled = autoBackup.folderUri != null,
                )
            }
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("封面缓存", style = MaterialTheme.typography.titleMedium)
            Text("清理已缓存的封面图，不影响收藏与历史",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            OtohaOutlinedButton(
                onClick = onClearCoverCache,
                label = if (clearingCoverCache) "正在清理…" else "清理封面缓存",
                enabled = !clearingCoverCache,
            )
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("本地诊断", style = MaterialTheme.typography.titleMedium)
            Text("仅保存在本机，不会自动上传",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            OtohaOutlinedButton(onClick = {
                val reports = (context.applicationContext as OtohaApplication).crashReports
                diagnosticMessage = if (copyDiagnostics(context, reports.diagnosticText())) "诊断信息已复制" else "复制失败，请重试"
            }, label = "复制诊断信息")
            diagnosticMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (clearOpen) AlertDialog(onDismissRequest = { clearOpen = false }, title = { Text("清除收听记录？") },
        text = { Text("最近收听、续播位置、每日作品明细、收听周榜和点过的标签会被清除，每日和累计时长也会归零。收藏与播放列表会保留。") },
        confirmButton = { OtohaTextButton(onClick = { onClear(); clearOpen = false }, label = "清除") },
        dismissButton = { OtohaTextButton(onClick = { clearOpen = false }, label = "取消") })
    pendingImport?.let { imported ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("导入个人数据？") },
            text = {
                Text(
                    "将覆盖当前本机数据：收藏 ${imported.favorites.size} 部 · " +
                        "列表 ${imported.playlists.size} 个 · 关注 ${imported.follows.size} 位 · " +
                        "收听 ${imported.dailyListeningMs.size} 天。",
                )
            },
            confirmButton = {
                OtohaTextButton(
                    onClick = {
                        pendingImport = null
                        onImportData(imported)
                    },
                    label = "导入",
                )
            },
            dismissButton = { OtohaTextButton(onClick = { pendingImport = null }, label = "取消") },
        )
    }
}

@Composable
private fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
        val press = rememberButtonPress()
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = press.modifier,
            interactionSource = press.interactionSource,
        )
    }
}

@Composable
private fun MiniPlayer(
    state: PlaybackUi,
    work: WorkSummary,
    recordMotion: PlayerSheetMotion,
    onOpenDetail: () -> Unit,
    onOpenPlayer: () -> Unit,
    onToggle: () -> Unit,
    positionMsFlow: StateFlow<Long>? = null,
) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "查看作品详情", onClick = onOpenDetail)) {
        FrostedPlayerColumn(work, tint = MaterialTheme.colorScheme.primaryContainer) { onArtwork ->
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniPlayerRecord(work, recordMotion, onArtwork)
                val trackTitle = state.track?.title?.takeIf(String::isNotBlank)
                val playbackStatus = state.recoveryStatus.message ?: "正在缓冲…".takeIf { state.buffering }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    val titleStyle = MaterialTheme.typography.titleSmall
                    if (trackTitle == null) {
                        ScrollingTitle(state.work?.title.orEmpty(), style = titleStyle)
                    } else {
                        CopyableTrackTitle(trackTitle, style = titleStyle)
                    }
                    val supportingText = playbackStatus ?: state.work?.circle.orEmpty()
                    if (supportingText.isNotBlank()) {
                        Text(
                            supportingText,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = if (playbackStatus == null) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OtohaTextButton(onClick = onToggle, label = if (state.showPause) "暂停" else "播放")
                OtohaIconButton(onClick = onOpenPlayer) {
                    Icon(painterResource(R.drawable.ic_player_expand), contentDescription = "打开播放器",
                        modifier = Modifier.rotate(180f))
                }
            }
            MiniPlayerProgressBar(
                durationMs = state.durationMs,
                fallbackPositionMs = state.positionMs,
                positionMsFlow = positionMsFlow,
            )
        }
    }
}

@Composable
private fun MiniPlayerProgressBar(
    durationMs: Long,
    fallbackPositionMs: Long,
    positionMsFlow: StateFlow<Long>?,
) {
    val positionMs = if (positionMsFlow != null) {
        positionMsFlow.collectAsStateWithLifecycle().value
    } else {
        fallbackPositionMs
    }
    LinearProgressIndicator(
        progress = { if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f },
        modifier = Modifier.fillMaxWidth().height(2.dp),
    )
}

/** Displays the active track, playback controls, and available track information. */
@Composable
internal fun PlayerScreen(
    state: PlaybackUi,
    work: WorkSummary,
    player: PlayerConnection,
    incognito: Boolean,
    sleepTimer: SleepTimer,
    onSleep: (SleepOption) -> Unit,
    retrying: Boolean,
    onRetry: () -> Unit,
    favorite: Boolean,
    onFavorite: () -> Unit,
    onOpenDetail: () -> Unit,
    onFacet: (FacetValue) -> Unit,
    modifier: Modifier = Modifier,
    playlistCount: Int = 0,
    onAddToPlaylist: (() -> Unit)? = null,
    recordMotion: PlayerSheetMotion? = null,
    positionMsFlow: StateFlow<Long>? = null,
) {
    var queueOpen by rememberSaveable(work.ref.key) { mutableStateOf(false) }
    var chaptersOpen by rememberSaveable(work.ref.key, state.track?.id) { mutableStateOf(false) }
    var subtitlesOpen by rememberSaveable(work.ref.key, state.track?.id, state.track?.subtitle) {
        mutableStateOf(false)
    }
    FrostedPlayerColumn(
        work = work,
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) { onArtwork ->
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBadge(
                text = PlayerInfo.playbackStatus(state, incognito),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            OtohaTextButton(
                onClick = onFavorite,
                label = if (favorite) "♥ 已收藏" else "♡ 收藏",
                modifier = Modifier.favoriteMotion(work.ref.key, favorite = favorite),
            )
            if (onAddToPlaylist != null) {
                OtohaTextButton(
                    onClick = onAddToPlaylist,
                    label = if (playlistCount > 0) "☷ 列表($playlistCount)" else "+ 列表",
                )
            }
            OtohaTextButton(onClick = onOpenDetail, label = "作品详情 ›")
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PlayerRecord(
                work = work,
                isPlaying = state.connected && state.isPlaying,
                modifier = recordMotion?.recordModifier ?: Modifier,
                onArtwork = onArtwork,
            )
            PlayerLevelMeter(audioLevel = player.audioLevel, modifier = Modifier.width(132.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val trackTitle = state.track?.title?.takeIf(String::isNotBlank)
            val titleStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
            if (trackTitle == null) {
                ScrollingTitle(work.title, style = titleStyle)
            } else {
                CopyableTrackTitle(trackTitle, style = titleStyle)
            }
            if (trackTitle != null && trackTitle != work.title) {
                ScrollingTitle(
                    work.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val credit = listOfNotNull(
                work.circle.takeIf(String::isNotBlank),
                work.actors.takeIf { it.isNotEmpty() }?.joinToString(" / "),
            ).joinToString(" · ")
            if (credit.isNotEmpty()) {
                Text(
                    credit,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                PlayerInfo.badges(work, state).forEach { badge ->
                    PlayerBadge(text = badge)
                }
            }
        }
        val manualRetry = state.recoveryStatus == RecoveryStatus.EXHAUSTED ||
            (state.recoveryStatus == RecoveryStatus.NONE && state.error != null)
        val statusText = state.recoveryStatus.message ?: state.error
        if (statusText != null) {
            Text(statusText, color = if (manualRetry) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.bodySmall)
        }
        if (manualRetry) {
            OtohaOutlinedButton(
                onClick = onRetry,
                label = if (retrying) "正在刷新播放地址…" else "刷新地址并重试",
                enabled = state.connected && !retrying,
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.frostedSurface,
            border = MaterialTheme.colorScheme.panelBorder,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PlayerTimelineControl(
                    work = work,
                    state = state,
                    positionMsFlow = positionMsFlow,
                    onSeek = player::seek,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OtohaIconButton(onClick = player::previous, enabled = state.index > 0) {
                        Icon(painterResource(R.drawable.ic_player_previous), contentDescription = "上一曲")
                    }
                    OtohaIconButton(
                        onClick = { player.seekBy(-PLAYER_SEEK_STEP_MS) },
                        enabled = state.connected && state.canSeek,
                    ) {
                        Icon(painterResource(R.drawable.ic_player_replay_5), contentDescription = "倒退 5 秒")
                    }
                    val playPress = rememberButtonPress()
                    FilledIconButton(
                        onClick = player::toggle,
                        modifier = Modifier.size(64.dp).then(playPress.modifier).semantics {
                            contentDescription = if (state.showPause) "暂停" else "播放"
                        },
                        interactionSource = playPress.interactionSource,
                    ) {
                        Crossfade(state.showPause, animationSpec = PageEntranceSpec, label = "Playback icon") { pause ->
                            Icon(
                                painterResource(if (pause) R.drawable.ic_player_pause else R.drawable.ic_player_play),
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                    OtohaIconButton(
                        onClick = { player.seekBy(PLAYER_SEEK_STEP_MS) },
                        enabled = state.connected && state.canSeek,
                    ) {
                        Icon(painterResource(R.drawable.ic_player_forward_5), contentDescription = "快进 5 秒")
                    }
                    OtohaIconButton(onClick = player::next, enabled = state.index < state.tracks.lastIndex) {
                        Icon(painterResource(R.drawable.ic_player_next), contentDescription = "下一曲")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OptionMenu(
                        label = "${state.speed.toString().removeSuffix(".0")}×",
                        description = "播放速度",
                        selected = state.speed,
                        options = listOf(.75f to "0.75×", 1f to "1×", 1.25f to "1.25×", 1.5f to "1.5×", 2f to "2×"),
                        onSelect = player::speed,
                        modifier = Modifier.weight(1f),
                    )
                    OptionMenu(
                        label = when (state.repeatMode) {
                            PlaybackRepeatMode.OFF -> "顺序"
                            PlaybackRepeatMode.ONE -> "单曲"
                            PlaybackRepeatMode.ALL -> "循环"
                        },
                        description = "循环模式",
                        selected = state.repeatMode,
                        options = RepeatMenuOptions,
                        onSelect = player::setRepeatMode,
                        modifier = Modifier.weight(1f),
                    )
                    SleepTimerMenu(sleepTimer = sleepTimer, onSleep = onSleep, modifier = Modifier.weight(1f))
                }
            }
        }
        // Cue length can change mid-track without moving the playback controls.
        if (state.track?.subtitle != null) Surface(
            color = MaterialTheme.colorScheme.frostedSurface,
            border = MaterialTheme.colorScheme.panelBorder,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .clickable(onClickLabel = "查看字幕时间轴", role = Role.Button) { subtitlesOpen = true },
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val colors = MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("实时字幕", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                    Text("时间轴 ›", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                }
                Text(
                    SubtitleDisplay.content(state.subtitleText, state.subtitleLoading, state.subtitleError),
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp),
                    color = when {
                        state.subtitleError != null -> colors.error
                        state.subtitleLoading || state.subtitleText.isBlank() -> colors.onSurfaceVariant
                        else -> colors.onSurface
                    },
                    minLines = 2,
                )
            }
        }
        AudioInfoCard(work = work, state = state, onFacet = onFacet)
        val chapterTrack = state.track?.takeIf { it.chapters.isNotEmpty() }
        if (chapterTrack != null) key(work.ref, chapterTrack.id) {
            PlayerChaptersSection(
                chapters = chapterTrack.chapters,
                chaptersOpen = chaptersOpen,
                onToggle = { chaptersOpen = !chaptersOpen },
                positionMsFlow = positionMsFlow,
                fallbackPositionMs = state.positionMs,
                onSeek = player::seek,
            )
        }
        HorizontalDivider()
        PlayerQueueSection(
            tracks = state.tracks,
            currentIndex = state.index,
            queueOpen = queueOpen,
            onToggle = { queueOpen = !queueOpen },
            onSelect = player::select,
        )
    }
    if (subtitlesOpen && state.track?.subtitle != null) {
        SubtitleTimelineSheet(
            state = state,
            onPlayCue = if (state.canPlayFromSubtitle) player::playFromSubtitle else null,
            onDismiss = { subtitlesOpen = false },
            positionMsFlow = positionMsFlow,
        )
    }
}

@Composable
private fun PlayerTimelineControl(
    work: WorkSummary,
    state: PlaybackUi,
    positionMsFlow: StateFlow<Long>?,
    onSeek: (Long) -> Unit,
) {
    var dragging by remember(work.ref, state.track?.id) { mutableStateOf(false) }
    var slider by remember(work.ref, state.track?.id) { mutableFloatStateOf(0f) }
    val livePositionMs = if (positionMsFlow != null) {
        positionMsFlow.collectAsStateWithLifecycle().value
    } else {
        state.positionMs
    }
    Box(Modifier.padding(horizontal = 16.dp)) {
        Column {
            Slider(
                value = if (dragging) slider else if (state.durationMs > 0)
                    (livePositionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f,
                enabled = state.durationMs > 0,
                modifier = Modifier.semantics { contentDescription = "播放进度" },
                onValueChange = { dragging = true; slider = it },
                onValueChangeFinished = {
                    onSeek((slider * state.durationMs).toLong())
                    dragging = false
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    time(if (dragging) (slider * state.durationMs).toLong() else livePositionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    time(state.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Seeking can briefly buffer, so draw the indicator over the timeline.
        if (state.buffering) {
            Box(Modifier.matchParentSize()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SleepTimerMenu(
    sleepTimer: SleepTimer,
    onSleep: (SleepOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    var nowMs by remember(sleepTimer) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(sleepTimer) {
        if (sleepTimer !is SleepTimer.Countdown) return@LaunchedEffect
        while (isActive) {
            nowMs = SystemClock.elapsedRealtime()
            delay(SLEEP_COUNTDOWN_TICK_MS)
        }
    }
    val sleepLabel = when (sleepTimer) {
        SleepTimer.Off -> "定时"
        is SleepTimer.Countdown -> {
            val remainingMs = (sleepTimer.deadlineMs - nowMs).coerceAtLeast(0)
            val remainingMinutes = (remainingMs + 59_999) / 60_000
            "约 $remainingMinutes 分钟"
        }
        is SleepTimer.AfterTrack -> "播完本轨"
        is SleepTimer.AfterWork -> "播完作品"
    }
    OptionMenu(
        label = sleepLabel,
        description = "睡眠定时",
        selected = sleepTimer.option,
        options = SleepMenuOptions,
        onSelect = onSleep,
        modifier = modifier,
    )
}

@Composable
private fun PlayerChaptersSection(
    chapters: List<Chapter>,
    chaptersOpen: Boolean,
    onToggle: () -> Unit,
    positionMsFlow: StateFlow<Long>?,
    fallbackPositionMs: Long,
    onSeek: (Long) -> Unit,
) {
    val activePositionMs = if (chaptersOpen && positionMsFlow != null) {
        positionMsFlow.collectAsStateWithLifecycle().value
    } else {
        fallbackPositionMs
    }
    val activeChapter = PlayerInfo.activeChapterIndex(chapters, activePositionMs)
    PlayerSection("章节", "${chapters.size}", chaptersOpen, onToggle) {
        if (chapters.size > LAZY_PLAYER_LIST_THRESHOLD) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(chapters, key = { index, chapter -> "${chapter.startMs}:$index" }) { index, chapter ->
                    PlayerChapterRow(
                        chapter = chapter,
                        isCurrent = index == activeChapter,
                        enabled = chaptersOpen,
                        onClick = { onSeek(chapter.startMs) },
                    )
                }
            }
        } else {
            chapters.forEachIndexed { index, chapter ->
                PlayerChapterRow(
                    chapter = chapter,
                    isCurrent = index == activeChapter,
                    enabled = chaptersOpen,
                    onClick = { onSeek(chapter.startMs) },
                )
            }
        }
    }
}

@Composable
private fun PlayerChapterRow(
    chapter: Chapter,
    isCurrent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val press = rememberButtonPress()
    Row(
        Modifier.fillMaxWidth().then(press.modifier)
            .clip(RoundedCornerShape(12.dp))
            .selectionTint(isCurrent, colors.primaryContainer)
            .clickable(
                enabled = enabled,
                interactionSource = press.interactionSource,
                onClick = onClick,
            )
            .semantics { selected = isCurrent }
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            chapter.title,
            Modifier.weight(1f).padding(end = 12.dp),
            color = if (isCurrent) colors.primary else colors.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            time(chapter.startMs),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlayerQueueSection(
    tracks: List<AudioTrack>,
    currentIndex: Int,
    queueOpen: Boolean,
    onToggle: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val queuePosition = if (tracks.isEmpty()) 0 else currentIndex + 1
    PlayerSection("播放队列", "$queuePosition / ${tracks.size}", queueOpen, onToggle) {
        if (tracks.size > LAZY_PLAYER_LIST_THRESHOLD) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(tracks, key = { index, track -> "${track.id}:$index" }) { index, track ->
                    PlayerQueueRow(
                        index = index,
                        track = track,
                        isCurrent = index == currentIndex,
                        enabled = queueOpen,
                        onSelect = { onSelect(index) },
                    )
                }
            }
        } else {
            tracks.forEachIndexed { index, track ->
                PlayerQueueRow(
                    index = index,
                    track = track,
                    isCurrent = index == currentIndex,
                    enabled = queueOpen,
                    onSelect = { onSelect(index) },
                )
            }
        }
    }
}

@Composable
private fun PlayerQueueRow(
    index: Int,
    track: AudioTrack,
    isCurrent: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val press = rememberButtonPress()
    CopyMenuAnchor(text = track.title, modifier = Modifier.fillMaxWidth()) { openCopyMenu ->
        Row(
            Modifier.fillMaxWidth().then(press.modifier).clip(RoundedCornerShape(12.dp))
                .selectionTint(isCurrent, colors.primaryContainer)
                .combinedClickable(
                    enabled = enabled,
                    interactionSource = press.interactionSource,
                    indication = ripple(),
                    onClick = onSelect,
                    onLongClick = openCopyMenu,
                    onLongClickLabel = OPEN_COPY_MENU_LABEL,
                )
                .semantics { selected = isCurrent }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("${index + 1}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            ScrollingTitle(
                track.title,
                Modifier.weight(1f),
                color = if (isCurrent) colors.primary else colors.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (track.durationMs > 0) {
                Text(
                    time(track.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun WorkRatingBadge(rating: ContentRating) {
    val label = PlayerInfo.ratingLabel(rating) ?: return
    PlayerBadge(
        text = label,
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )
}

@Composable
internal fun PlayerBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(modifier = modifier, color = containerColor, shape = RoundedCornerShape(999.dp)) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = BadgeVerticalPadding),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AudioInfoCard(
    work: WorkSummary,
    state: PlaybackUi,
    modifier: Modifier = Modifier,
    onFacet: ((FacetValue) -> Unit)? = null,
) {
    val rows = remember(work, state.track, state.tracks, state.index, state.durationMs) {
        PlayerInfo.infoRows(work, state)
    }
    val tagFacets = remember(work.facets) { PlayerInfo.tagFacets(work) }
    val tagLabels = remember(work.tags) { PlayerInfo.tagLabels(work) }
    Surface(
        color = MaterialTheme.colorScheme.frostedSurface,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth().frostedCardBorder(18.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "音频信息",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            rows.forEach { row ->
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        row.label,
                        modifier = Modifier.padding(end = 12.dp).alignByBaseline(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        row.value,
                        modifier = Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            if (tagFacets.isNotEmpty() || tagLabels.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(top = 2.dp))
                Text(
                    "作品标签",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    key(work.ref) {
                        WorkTagChips(tagFacets, tagLabels, onFacet, maxWidth = 220.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkTagChips(
    facets: List<FacetValue>,
    labels: List<String>,
    onFacet: ((FacetValue) -> Unit)?,
    maxWidth: Dp,
) {
    val modifier = Modifier.widthIn(max = maxWidth)
    val wave = rememberTagWave()
    if (facets.isNotEmpty() && onFacet != null) {
        facets.forEachIndexed { index, facet ->
            WorkFacetChip(
                label = facet.name,
                modifier = modifier.floatingTag(wave, index),
                onClick = { onFacet(facet) },
            )
        }
    } else {
        val visibleLabels = labels.ifEmpty { facets.map { it.name } }
        visibleLabels.forEachIndexed { index, label ->
            WorkFacetChip(label = label, modifier = modifier.floatingTag(wave, index))
        }
    }
}

@Composable
internal fun <T> OptionMenu(label: String, description: String, selected: T?, options: List<Pair<T, String>>,
    onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val press = rememberButtonPress()
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "menu arrow",
    )
    Box(modifier, propagateMinConstraints = true) {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.heightIn(min = 48.dp).semantics {
                contentDescription = description
                stateDescription = label
            }.then(press.modifier),
            interactionSource = press.interactionSource,
        ) {
            ButtonLabel(label, Modifier.weight(1f, fill = false), maxLines = 1)
            Icon(painterResource(R.drawable.ic_player_expand), contentDescription = null,
                modifier = Modifier.padding(start = 4.dp).size(16.dp).rotate(arrowRotation))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, title) ->
                val itemPress = rememberButtonPress()
                DropdownMenuItem(
                    text = { ButtonLabel(title) },
                    onClick = { expanded = false; onSelect(value) },
                    modifier = Modifier.semantics { this.selected = selected == value }.then(itemPress.modifier),
                    trailingIcon = { if (selected == value) Text("✓", color = MaterialTheme.colorScheme.primary) },
                    interactionSource = itemPress.interactionSource,
                )
            }
        }
    }
}

/** Keeps section content mounted until its exit transition completes. */
@Composable
internal fun PlayerSection(
    title: String,
    detail: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val press = rememberButtonPress()
    val chevronRotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = PanelFloatSpec,
        label = "Player section chevron",
    )
    Column {
        TextButton(
            onClick = onToggle,
            interactionSource = press.interactionSource,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                stateDescription = if (expanded) "已展开" else "已折叠"
            }.then(press.modifier),
        ) {
            Text(
                title,
                Modifier.weight(1f).clipToBounds(),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                Modifier.weight(0.6f, fill = false).clipToBounds(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                painterResource(R.drawable.ic_player_expand),
                contentDescription = null,
                modifier = Modifier.padding(start = 8.dp).size(18.dp).graphicsLayer {
                    rotationZ = chevronRotation.value
                },
            )
        }
        val contentSemantics = if (expanded) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(PanelSizeSpec, expandFrom = Alignment.Top) + fadeIn(PanelFloatSpec),
            exit = shrinkVertically(PanelSizeSpec, shrinkTowards = Alignment.Top) + fadeOut(PanelFloatSpec),
        ) {
            Column(
                modifier = contentSemantics.padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun LinkDialog(onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("打开作品链接或 RJ 号") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("链接或 RJ 号") },
            placeholder = { Text("RJ123456 或作品链接") }, singleLine = true) },
        confirmButton = {
            OtohaTextButton(onClick = { onOpen(text) }, label = "打开", enabled = text.isNotBlank())
        },
        dismissButton = { OtohaTextButton(onClick = onDismiss, label = "取消") })
}

@Composable
private fun Loading(label: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.dp)
        Text(label, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
internal fun EmptyState(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 36.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.secondary)
}

@Composable
private fun ErrorCard(error: String, onRetry: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium)
            OtohaTextButton(onClick = onRetry, label = "重试")
        }
    }
}

private fun time(ms: Long): String = PlayerInfo.formatDuration(ms)
