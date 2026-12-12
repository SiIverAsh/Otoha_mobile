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
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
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
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.annotation.DrawableRes
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.AsmrOneClient
import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.LanguageEdition
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkLanguageEditions
import io.github.otoha.core.WorkSummary
import io.github.otoha.core.requestHeaders
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val PANEL_DURATION_MS = 280
private const val PAGE_DURATION_MS = 220
private const val PAGE_INITIAL_ALPHA = 0.65f
private const val DETAIL_EXIT_SCALE = 0.9f
private const val PLAYER_SHEET_HEIGHT_FRACTION = 0.9f
private const val PLAYER_SEEK_STEP_MS = 5_000L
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

private data class BottomNavTab(
    val label: String,
    @param:DrawableRes val iconRes: Int,
    @param:DrawableRes val selectedIconRes: Int,
)

private val BottomNavTabs = listOf(
    BottomNavTab("发现", R.drawable.ic_nav_explore, R.drawable.ic_nav_explore_filled),
    BottomNavTab("收藏", R.drawable.ic_nav_favorite, R.drawable.ic_nav_favorite_filled),
    BottomNavTab("最近", R.drawable.ic_nav_recent, R.drawable.ic_nav_recent_filled),
    BottomNavTab("设置", R.drawable.ic_nav_settings, R.drawable.ic_nav_settings_filled),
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
    val followCheck by vm.followCheck.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val incognito by vm.store.incognito.collectAsStateWithLifecycle()
    val playbackShell by vm.player.shellState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var linkOpen by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchDraft by rememberSaveable { mutableStateOf("") }
    var searchSource by rememberSaveable { mutableStateOf(SourceId.ASMR_ONE) }
    // Keep grid positions alive while the detail screen replaces the grid.
    val catalogGridState = key(state.source, state.category, state.filters, state.releaseOrder, state.catalog.page) {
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
    val selectedPlaylist = personal.playlists.firstOrNull { it.id == selectedPlaylistId }
    val followedFacets = remember(personal.follows) { personal.follows.map { it.facet } }
    val followedFacetKeys = remember(followedFacets) { followedFacets.mapTo(mutableSetOf(), FacetValue::key) }
    val visibleFollowUpdates = remember(personal.followUpdates, personal.showRestricted) {
        personal.followUpdates.filter { personal.showRestricted || it.rating == ContentRating.GENERAL }
    }
    var followUpdatesOpen by rememberSaveable { mutableStateOf(false) }
    var snoozedFollowKeys by rememberSaveable { mutableStateOf(listOf<String>()) }
    val snoozedFollowKeySet = remember(snoozedFollowKeys) { snoozedFollowKeys.toHashSet() }
    LaunchedEffect(visibleFollowUpdates) {
        val activeKeys = visibleFollowUpdates.mapTo(hashSetOf(), FollowUpdate::key)
        val retained = snoozedFollowKeys.filter { it in activeKeys }
        if (retained.size != snoozedFollowKeys.size) snoozedFollowKeys = retained
    }
    val snoozeVisibleFollowUpdates: () -> Unit = {
        snoozedFollowKeys = visibleFollowUpdates.map(FollowUpdate::key)
        followUpdatesOpen = false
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
        inDetail -> "detail"
        searchOpen -> "search"
        tab == 1 && librarySection == LibrarySection.PLAYLISTS -> "tab-1-playlists-${selectedPlaylist?.id.orEmpty()}"
        tab == 1 && librarySection == LibrarySection.FOLLOWS -> "tab-1-follows"
        tab == 2 && weeklyListeningOpen -> WEEKLY_LIST_KEY
        tab == 2 && selectedListeningDay != null -> "tab-2-day-$selectedListeningDay"
        else -> "tab-$tab"
    }
    var closingDetail by remember { mutableStateOf<WorkDetail?>(null) }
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
    val isDiscoveryVisible = tab == 0 && !inDetail && !searchOpen
    val showRecommendations = isDiscoveryVisible && !incognito &&
        state.filters.isEmpty && state.category == "allages"
    val active = playbackShell.work?.takeIf(vm::visible)
    var hasRenderedInitialPage by remember { mutableStateOf(false) }
    val pageMotion = remember(inDetail, searchOpen, tab, inListeningStats) {
        Animatable(if (hasRenderedInitialPage) 0f else 1f)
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
    if (showRecommendations) {
        DisposableEffect(vm) {
            vm.setRecommendationsVisible(true)
            onDispose { vm.setRecommendationsVisible(false) }
        }
    }
    BackHandler(inDetail || searchOpen || isDetailDismissing || inPlaylistDetail || inListeningStats, onBack = navigateBack)

    Scaffold(
        topBar = {
            Column {
            TopAppBar(title = {
                Column {
                    Text(when {
                        inDetail -> "作品详情"
                        searchOpen -> "全局搜索"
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
                if (!inDetail && !searchOpen) {
                    OtohaTextButton(onClick = { searchOpen = true }, label = "全局搜索")
                    if (tab == 0) OtohaTextButton(onClick = { linkOpen = true }, label = "打开链接")
                }
            },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
            if (!playbackShell.connected && playbackShell.error != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("播放器连接失败", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                OtohaTextButton(onClick = vm.player::retryConnection, label = "重新连接")
            }
            val showFollowBanner = visibleFollowUpdates.any { it.key !in snoozedFollowKeySet } &&
                !followUpdatesOpen && !inDetail && !isDetailDismissing && !searchOpen &&
                !(tab == 1 && librarySection == LibrarySection.FOLLOWS)
            AnimatedVisibility(
                visible = showFollowBanner,
                enter = expandVertically(PanelSizeSpec, expandFrom = Alignment.Top) + fadeIn(PanelFloatSpec),
                exit = shrinkVertically(PanelSizeSpec, shrinkTowards = Alignment.Top) + fadeOut(PanelFloatSpec),
            ) {
                FollowUpdatesBanner(
                    updates = visibleFollowUpdates,
                    onReview = { followUpdatesOpen = true },
                    onSnooze = snoozeVisibleFollowUpdates,
                )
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
                            onOpenDetail = { vm.open(active) },
                            onOpenPlayer = { playerOpen = true },
                            onToggle = vm.player::toggle,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                NavigationBar(
                    modifier = Modifier.heightIn(min = 84.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 0.dp,
                ) {
                    BottomNavTabs.forEachIndexed { index, item ->
                        val isSelected = tab == index && !inDetail && !searchOpen
                        val press = rememberButtonPress()
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = {
                                vm.closeDetail()
                                searchOpen = false
                                if (index == 2 && tab == 2) closeListeningStats()
                                tab = index
                            },
                            modifier = press.modifier.padding(vertical = 2.dp),
                            interactionSource = press.interactionSource,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            icon = {
                                val navIcon: @Composable () -> Unit = {
                                    Icon(
                                        painter = painterResource(if (isSelected) item.selectedIconRes else item.iconRes),
                                        contentDescription = null,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                                if (index == 1 && visibleFollowUpdates.isNotEmpty()) {
                                    val count = visibleFollowUpdates.size
                                    BadgedBox(
                                        badge = {
                                            Badge {
                                                Text(if (count > 99) "99+" else count.toString())
                                            }
                                        },
                                    ) {
                                        navIcon()
                                    }
                                } else {
                                    navIcon()
                                }
                            },
                            label = {
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        }, snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val pageModifier = Modifier.fillMaxSize().graphicsLayer {
            val progress = pageMotion.value
            alpha = PAGE_INITIAL_ALPHA + (1f - PAGE_INITIAL_ALPHA) * progress
            translationY = 8.dp.toPx() * (1f - progress)
        }
        Box(Modifier.fillMaxSize().padding(padding).clipToBounds()) {
            listStates.SaveableStateProvider(listKey) {
                Box(pageModifier) {
                    when {
                        inDetail -> Unit
                        searchOpen -> SearchScreen(state.search, searchGridStates.getValue(searchSource), personal.showRestricted, searchDraft,
                            { searchDraft = it }, vm::search, searchSource, { searchSource = it },
                            vm::loadSearchPage, vm::open, { searchOpen = false; tab = 3 }, vm::selectSearchReleaseOrder)
                        tab == 0 -> {
                            val selection = state.catalogSelection
                            val key = selection.key
                            val displayedPage = state.catalog.page
                            val recommendations = if (showRecommendations) {
                                state.recommendations.filter(vm::visible)
                            } else emptyList()
                            CatalogScreen(state, catalogGridState, personal.showRestricted, vm::selectSource, vm::selectCategory,
                                vm::open, { vm.loadCatalogPage(key, it) },
                                { vm.openFacetPicker(selection.source, it) }, vm::removeFacet, vm::clearFacets, { tab = 3 },
                                recommendations = recommendations, onReleaseOrder = vm::selectReleaseOrder,
                                onRetrySeriesMembers = { vm.retrySeriesMembers(key, displayedPage) },
                                followActions = {
                                    FollowFacetActions(selection.filters.values, followedFacetKeys, vm::setFollowed)
                                },
                            )
                        }
                        tab == 1 -> {
                            when {
                                librarySection == LibrarySection.FAVORITES -> LocalWorks(
                                    title = "收藏",
                                    works = personal.favorites.filter(vm::visible).map(vm::withKnownSeries),
                                    empty = "把喜欢的作品留在这里",
                                    gridState = favoritesGridState,
                                    onOpen = vm::open,
                                    order = favoriteOrder,
                                    onReleaseOrder = { favoriteOrder = it },
                                    pageSize = AsmrOneClient.CATALOG_PAGE_SIZE,
                                    topBar = {
                                        LibrarySectionHeader(
                                            selected = LibrarySection.FAVORITES,
                                            playlistCount = personal.playlists.size,
                                            onSelect = selectLibrarySection,
                                            followUpdateCount = visibleFollowUpdates.size,
                                        )
                                    },
                                )
                                librarySection == LibrarySection.FOLLOWS -> FollowedCreatorsScreen(
                                    follows = followedFacets,
                                    updates = visibleFollowUpdates,
                                    check = followCheck,
                                    onCheck = { vm.checkFollowUpdates(force = true) },
                                    onOpenUpdate = openFollowUpdate,
                                    onAcknowledgeUpdate = { vm.acknowledgeFollowUpdates(listOf(it)) },
                                    onAcknowledgeAll = { vm.acknowledgeFollowUpdates(visibleFollowUpdates) },
                                    onOpenFacet = {
                                        vm.browseFollow(it)
                                        tab = 0
                                    },
                                    onUnfollow = { vm.setFollowed(it, false) },
                                    header = {
                                        LibrarySectionHeader(
                                            selected = LibrarySection.FOLLOWS,
                                            playlistCount = personal.playlists.size,
                                            onSelect = selectLibrarySection,
                                            followUpdateCount = visibleFollowUpdates.size,
                                        )
                                    },
                                )
                                selectedPlaylist != null -> {
                                    val visibleWorks = selectedPlaylist.works.filter(vm::visible).map(vm::withKnownSeries)
                                    PlaylistDetailScreen(
                                        playlist = selectedPlaylist,
                                        visibleWorks = visibleWorks,
                                        hiddenCount = selectedPlaylist.works.size - visibleWorks.size,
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
                                    onSelectSection = selectLibrarySection,
                                    followUpdateCount = visibleFollowUpdates.size,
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
                                LocalWorks("最近收听", personal.recent.filter(vm::visible).map(vm::withKnownSeries), "开始播放后会在这里留下记录",
                                    recentGridState, vm::open, recentOrder, { recentOrder = it },
                                    leading = {
                                        personal.snapshot?.takeIf { vm.visible(it.work) }?.let { snapshot ->
                                            val shape = RoundedCornerShape(18.dp)
                                            Card(
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = shape,
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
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
                        else -> SettingsScreen(personal.showRestricted, incognito, vm::setRestricted, vm.store::setIncognito,
                            onClear = vm.store::clearHistory, currentMirror = personal.asmrOneApiBaseUrl,
                            onMirror = vm::setAsmrOneMirror, clearingCoverCache = state.clearingCoverCache,
                            onClearCoverCache = vm::clearCoverCache, themeMode = personal.themeMode,
                            onTheme = vm.store::setThemeMode)
                    }
                }
            }
            WorkDetailTransition(
                visible = inDetail,
                dismissing = isDetailDismissing,
                onDismissed = { closingDetail = null },
            ) {
                val displayedDetail = detail ?: closingDetail?.takeIf { vm.visible(it.summary) }
                if (state.detailLoading) {
                    Box(pageModifier) { Loading("正在读取作品与曲目…") }
                } else if (displayedDetail != null) {
                    Box(
                        (if (isDetailDismissing) Modifier.fillMaxSize() else pageModifier)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        DetailScreen(
                            displayedDetail,
                            favorite = personal.favorites.any { it.ref.key == displayedDetail.summary.ref.key },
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
                            followCredits = {
                                FollowCreditsButton(displayedDetail.summary.facets, followedFacetKeys, vm::setFollowed)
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
        ModalBottomSheet(
            onDismissRequest = { playerOpen = false },
            // Keep the sheet anchor stable as the queue and chapters expand.
            modifier = Modifier.fillMaxHeight(PLAYER_SHEET_HEIGHT_FRACTION),
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            PlayerScreen(
                state = sheetPlayback,
                work = active,
                player = vm.player,
                incognito = incognito,
                sleepTimer = sleepTimer,
                onSleep = vm.player::setSleepTimer,
                retrying = state.restoring,
                onRetry = vm::retryPlayback,
                favorite = personal.favorites.any { it.ref.key == active.ref.key },
                onFavorite = { vm.store.toggleFavorite(active) },
                onOpenDetail = {
                    playerOpen = false
                    vm.open(active)
                },
                onFacet = { facet ->
                    playerOpen = false
                    vm.selectDetailFacet(active, facet)
                    searchOpen = false
                    tab = 0
                },
                playlistCount = personal.playlists.count { playlist ->
                    playlist.works.any { it.ref.key == active.ref.key }
                },
                onAddToPlaylist = { playlistTarget = active },
                modifier = Modifier.padding(horizontal = 24.dp),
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
    if (followUpdatesOpen && visibleFollowUpdates.isNotEmpty() && !inDetail && !isDetailDismissing &&
        !(playerOpen && active != null) && !linkOpen && playlistTarget == null && state.facetPicker == null
    ) {
        FollowUpdatesSheet(
            updates = visibleFollowUpdates,
            onSnooze = snoozeVisibleFollowUpdates,
            onOpen = { update ->
                if (update is FollowUpdate.Source) snoozeVisibleFollowUpdates()
                openFollowUpdate(update)
            },
            onAcknowledge = { vm.acknowledgeFollowUpdates(listOf(it)) },
            onAcknowledgeAll = {
                followUpdatesOpen = false
                vm.acknowledgeFollowUpdates(visibleFollowUpdates)
            },
            onNavigateToFollows = {
                snoozeVisibleFollowUpdates()
                searchOpen = false
                tab = 1
                selectLibrarySection(LibrarySection.FOLLOWS)
            },
        )
    }
}

/** Keeps the detail composed while its controlled return animation runs. */
@Composable
internal fun WorkDetailTransition(
    visible: Boolean,
    dismissing: Boolean,
    onDismissed: () -> Unit,
    content: @Composable () -> Unit,
) {
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = visible
    val hasExited = !visibility.currentState && visibility.isIdle
    LaunchedEffect(dismissing, hasExited) {
        if (dismissing && hasExited) onDismissed()
    }
    AnimatedVisibility(
        visibleState = visibility,
        enter = EnterTransition.None,
        exit = if (dismissing) {
            scaleOut(PanelFloatSpec, targetScale = DETAIL_EXIT_SCALE) + fadeOut(PanelFloatSpec)
        } else {
            ExitTransition.None
        },
    ) {
        val modifier = if (dismissing) {
            Modifier.clearAndSetSemantics { hideFromAccessibility() }.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
        } else {
            Modifier
        }
        Box(modifier) { content() }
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
    onRetrySeriesMembers: () -> Unit,
    followActions: (@Composable () -> Unit)? = null,
) {
    val selectedSeries = state.filters.values.firstOrNull { it.kind == FacetKind.SERIES }
    PagedWorkList(state.catalog, gridState, restricted, onPage, onDisplaySettings,
        if (state.filters.isEmpty) "音源暂未返回作品" else "本页没有符合当前条件的作品",
        state.source.other(), onSource,
        workItems = { workGridItems(WorkLanguageEditions.mergeCatalogWorks(it), onOpen, selectedSeries) }) {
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
                        selected = state.filters.values.any { it.kind == kind },
                        onClick = { onPickFacet(kind) },
                        label = kind.title(),
                    )
                }
            }
        }
        if (!state.filters.isEmpty) fullWidthItem {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.filters.values.forEach { value ->
                        val press = rememberButtonPress()
                        InputChip(
                            selected = true,
                            onClick = { onRemoveFacet(value) },
                            modifier = Modifier.widthIn(max = 240.dp).then(press.modifier),
                            label = { ButtonLabel("${value.kind.title()}：${value.name}", maxLines = 1) },
                            trailingIcon = { Text("×") },
                            interactionSource = press.interactionSource,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("作品需同时符合所选条件",
                        Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    OtohaTextButton(onClick = onClearFacets, label = "清空筛选")
                }
                followActions?.invoke()
            }
        }
        if (state.source == SourceId.ASMR18 && state.filters.isEmpty) fullWidthItem {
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
        state.catalog.seriesRetry?.let { retry ->
            fullWidthItem {
                Column {
                    Text("本页有 ${retry.failedWorkNumbers.size} 部系列作品加载失败",
                        style = MaterialTheme.typography.bodyMedium)
                    OtohaTextButton(onClick = onRetrySeriesMembers, label = "重试失败作品",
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
                ) { onOpen(work) }
            }
        }
    }
}

@Composable
private fun SearchScreen(
    search: SearchUi, gridState: LazyGridState, restricted: Boolean, draft: String, onDraft: (String) -> Unit,
    onSearch: (String) -> Unit, source: SourceId, onSource: (SourceId) -> Unit,
    onPage: (SourceId, Int) -> Unit, onOpen: (WorkSummary) -> Unit, onDisplaySettings: () -> Unit,
    onReleaseOrder: (ReleaseOrder?) -> Unit,
) {
    val order = search.releaseOrder.takeIf { source == SourceId.ASMR_ONE }
    val focus = LocalFocusManager.current
    val submit = {
        if (draft.isNotBlank()) {
            focus.clearFocus()
            onSearch(draft)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = draft, onValueChange = onDraft, modifier = Modifier.weight(1f),
                    singleLine = true, label = { Text("作品关键词") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }))
                OtohaButton(onClick = submit, label = "搜索", enabled = draft.isNotBlank())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceId.entries.forEach { option ->
                    val status = search.pages[option]?.searchStatus(restricted)
                    val press = rememberButtonPress()
                    FilterChip(
                        selected = source == option,
                        onClick = { onSource(option) },
                        modifier = Modifier.weight(1f).then(press.modifier),
                        interactionSource = press.interactionSource,
                        label = {
                            Column(Modifier.padding(vertical = 4.dp)) {
                                ButtonLabel(option.displayName(), maxLines = 1)
                                status?.let {
                                    Text(it, Modifier.clipToBounds(), style = MaterialTheme.typography.labelSmall, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        },
                    )
                }
            }
            if (search.keyword.isNotEmpty()) {
                WorkListHeading(
                    title = "“${search.keyword}”的搜索结果", order = order,
                    onReleaseOrder = onReleaseOrder.takeIf { source == SourceId.ASMR_ONE },
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        if (search.keyword.isEmpty()) {
            Box(Modifier.padding(horizontal = 20.dp)) { EmptyState("输入关键词，同时搜索两个音源。") }
        } else {
            PagedWorkList(search.pages[source] ?: CatalogUi(), gridState, restricted, { onPage(source, it) },
                onDisplaySettings, "此音源未找到相关作品", source.other(), onSource,
                workItems = { individualWorkItems(WorkLanguageEditions.mergeCatalogWorks(it), onOpen) })
        }
    }
}

@Composable
private fun PagedWorkList(
    catalog: CatalogUi, gridState: LazyGridState, restricted: Boolean,
    onPage: (Int) -> Unit,
    onDisplaySettings: () -> Unit, emptyMessage: String,
    otherSource: SourceId, onSource: (SourceId) -> Unit,
    workItems: LazyGridScope.(List<WorkSummary>) -> Unit, header: LazyGridScope.() -> Unit = {},
) {
    val visibility = remember(catalog.works, restricted) { CatalogVisibility.from(catalog.works, restricted) }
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
            workItems(visibility.visible)
            val showEmptyState = visibility.visible.isEmpty() && (catalog.seriesRetry == null || visibility.hiddenCount > 0)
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
    onClick: () -> Unit,
) {
    var showMetadata by remember(work.ref) { mutableStateOf(false) }
    var attempt by remember(work.ref) { mutableIntStateOf(0) }
    val needsCast = work.ref.source == SourceId.ASMR18 && work.actors.isEmpty()
    val metadata = rememberWorkMetadata(work, needed = needsCast || showMetadata, attempt = attempt)
    val releaseDate = rememberWorkReleaseDate(work)
    val press = rememberButtonPress()
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.fillMaxWidth(), propagateMinConstraints = true) {
        Card(
            modifier = Modifier.fillMaxWidth().then(press.modifier).clip(shape).combinedClickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = "打开作品详情",
                onLongClickLabel = "查看作品资料",
                onLongClick = { showMetadata = true },
                onClick = onClick,
            ),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = shape,
        ) {
            WorkCardContent(work, showSource, releaseDate, metadata)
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
) {
    Box(Modifier.fillMaxWidth().aspectRatio(WORK_COVER_ASPECT_RATIO)) {
        Cover(work, Modifier.fillMaxSize())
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
internal fun Cover(work: WorkSummary, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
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
            modifier = Modifier.width(HeaderCoverWidth).aspectRatio(WORK_COVER_ASPECT_RATIO).semantics {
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
) {
    val tracksByDirectory = remember(detail.tracks) { detail.tracks.groupBy { it.directory } }
    val hasSingleChapterQueue = remember(tracksByDirectory, detail.tracks) {
        tracksByDirectory.size == 1 && detail.tracks.all { it.clipStartMs != null }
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
                    detail.summary.title,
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
                if (circle != null) {
                    WorkFacetChip(label = circle.name, onClick = { onFacet(circle) })
                } else if (detail.summary.circle.isNotBlank()) {
                    WorkFacetChip(label = detail.summary.circle)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OtohaOutlinedButton(onClick = onFavorite, label = if (favorite) "♥ 已收藏" else "♡ 收藏")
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
        item {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            if (hasSingleChapterQueue) {
                Text("章节曲目", style = MaterialTheme.typography.titleMedium)
                Text("从所选章节开始顺序播放", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        tracksByDirectory.forEach { (directory, tracks) ->
            val firstTrack = tracks.first()
            val sourceTitle = firstTrack.sourceTrackTitle ?: firstTrack.title.takeIf {
                detail.summary.ref.source == SourceId.ASMR18 && firstTrack.clipStartMs == null
            }
            if (!hasSingleChapterQueue) {
                item(key = "folder:$directory") {
                    val heading = Modifier.padding(top = 10.dp).semantics { heading() }
                    val style = MaterialTheme.typography.labelLarge
                    val color = MaterialTheme.colorScheme.primary
                    if (sourceTitle != null) {
                        CopyMenuAnchor(text = sourceTitle) { openCopyMenu ->
                            ScrollingTitle(
                                sourceTitle,
                                modifier = heading.copyMenuOnLongPress(openCopyMenu),
                                style = style,
                                color = color,
                            )
                        }
                    } else {
                        Text(directory.joinToString(" / ").ifBlank { "作品音轨" }, heading, style = style, color = color)
                    }
                }
            }
            items(tracks, key = { "track:${it.id}" }) { track ->
                val title = if (track.clipStartMs == null && track.title == sourceTitle) {
                    "整轨播放"
                } else {
                    track.title
                }
                val playTrack = if (connected) ({ onPlay(track) }) else null
                DetailTrackButton(track, title = title, onPlay = playTrack)
            }
        }
        if (detail.tracks.isEmpty()) item { EmptyState("此作品暂无可播放的音轨") }
    }
}

@Composable
private fun DetailTrackButton(track: AudioTrack, title: String, onPlay: (() -> Unit)?) {
    val press = rememberButtonPress()
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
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
        Card(modifier = press.modifier, colors = cardColors) {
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
    val modifier = Modifier.widthIn(max = 240.dp)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (series != null) {
            WorkFacetChip(
                label = "系列 · ${series.name}",
                copyText = series.name,
                onClick = { onFacet(series) },
            )
        }
        facets.forEach { facet ->
            WorkFacetChip(
                label = facet.name,
                modifier = modifier,
                onClick = { onFacet(facet) },
            )
        }
        labels.filterNot(facetNames::contains).forEach { label ->
            WorkFacetChip(label = label, modifier = modifier)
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

/** Sorts the full library before splitting it into pages. */
@Composable
internal fun LocalWorks(title: String, works: List<WorkSummary>, empty: String,
    gridState: LazyGridState, onOpen: (WorkSummary) -> Unit,
    order: ReleaseOrder?, onReleaseOrder: (ReleaseOrder?) -> Unit,
    pageSize: Int? = null,
    topBar: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null) {
    val orderedWorks = remember(works, order) { works.sortedByReleaseDate(order) }
    var requestedPage by rememberSaveable(order) { mutableIntStateOf(1) }
    val catalog = pageSize?.let { orderedWorks.localPage(requestedPage, it) }
    val onPage: (Int) -> Unit = { page ->
        requestedPage = page
        gridState.requestScrollToItem(0)
    }
    val currentPage = catalog?.page?.coerceAtLeast(1)
    if (currentPage != null && currentPage != requestedPage) {
        LaunchedEffect(currentPage) { onPage(currentPage) }
    }
    Column(Modifier.fillMaxSize()) {
        WorkGrid(gridState, Modifier.weight(1f)) {
            if (topBar != null) fullWidthItem { topBar() }
            fullWidthItem {
                WorkListHeading(title, order, onReleaseOrder,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold))
            }
            if (leading != null) fullWidthItem {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { leading() }
            }
            individualWorkItems(catalog?.works ?: orderedWorks, onOpen)
            if (works.isEmpty()) fullWidthItem { EmptyState(empty) }
        }
        if (catalog != null && catalog.page > 0) {
            WorkPageControls(catalog, gridState, onPage)
        }
    }
}

/** Shows the active order alongside the list it controls. */
@Composable
internal fun WorkListHeading(
    title: String, order: ReleaseOrder?, onReleaseOrder: ((ReleaseOrder?) -> Unit)?,
    modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = style,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun SettingsScreen(restricted: Boolean, incognito: Boolean, onRestricted: (Boolean) -> Unit,
    onIncognito: (Boolean) -> Unit, onClear: () -> Unit, currentMirror: String,
    onMirror: (String) -> Unit, clearingCoverCache: Boolean, onClearCoverCache: () -> Unit,
    themeMode: ThemeMode, onTheme: (ThemeMode) -> Unit) {
    var clearOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var diagnosticMessage by remember { mutableStateOf<String?>(null) }
    var mirrorDraft by rememberSaveable(currentMirror) { mutableStateOf(currentMirror) }
    val mirrorProblem = runCatching { MirrorSettings.normalize(mirrorDraft) }.exceptionOrNull()?.message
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
        SettingSwitch("显示受限和未分级作品", "同时作用于浏览、推荐、收藏、播放列表、最近收听与恢复入口", restricted, onRestricted)
        HorizontalDivider()
        SettingSwitch(
            "无痕聆听",
            "暂停记录收听历史、时长、进度和点过的标签，并隐藏猜你喜欢。关闭后重新选曲才恢复收听记录。封面缓存单独管理。",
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
                supportingText = { Text(mirrorProblem ?: "填写 API 根地址，不要附加 /api/works 或查询参数") })
            OtohaOutlinedButton(
                onClick = { onMirror(mirrorDraft) },
                label = "应用镜像",
                enabled = mirrorProblem == null && MirrorSettings.normalize(mirrorDraft) != currentMirror,
            )
            Text("应用后重新载入 ASMR.one 目录，当前播放继续使用已取得的地址。ASMR18 直接访问固定站点。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("个人数据", style = MaterialTheme.typography.titleMedium)
            Text(
                "收藏、播放列表、最近收听、累计收听时长、续播位置和点过的标签仅保存在本机。推荐时会向音源查询匹配的标签。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            OtohaOutlinedButton(onClick = { clearOpen = true }, label = "清除收听记录")
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("封面缓存", style = MaterialTheme.typography.titleMedium)
            Text("封面可缓存在内存与本机磁盘中，无痕模式也可能缓存封面。清理不会删除收藏、历史或进度；再次浏览时会重新缓存。音频仅在线缓冲，不下载到本地。",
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
            Text("复制设备、应用版本与最近的异常信息。诊断只保存在本机，不会自动上传。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            OtohaOutlinedButton(onClick = {
                val reports = (context.applicationContext as OtohaApplication).crashReports
                diagnosticMessage = if (copyDiagnostics(context, reports.diagnosticText())) "诊断信息已复制" else "复制失败，请重试"
            }, label = "复制诊断信息")
            diagnosticMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Text("Otoha Mobile\n直接连接音源，在线流式聆听", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary)
    }
    if (clearOpen) AlertDialog(onDismissRequest = { clearOpen = false }, title = { Text("清除收听记录？") },
        text = { Text("最近收听、续播位置、每日作品明细、收听周榜和点过的标签会被清除，每日和累计时长也会归零。收藏与播放列表会保留。") },
        confirmButton = { OtohaTextButton(onClick = { onClear(); clearOpen = false }, label = "清除") },
        dismissButton = { OtohaTextButton(onClick = { clearOpen = false }, label = "取消") })
}

@Composable
private fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun MiniPlayer(state: PlaybackUi, onOpenDetail: () -> Unit, onOpenPlayer: () -> Unit, onToggle: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "查看作品详情", onClick = onOpenDetail)) {
        Column {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val trackTitle = state.track?.title?.takeIf(String::isNotBlank)
                val playbackStatus = state.recoveryStatus.message ?: "正在缓冲…".takeIf { state.buffering }
                Column(Modifier.weight(1f)) {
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
            LinearProgressIndicator(progress = { if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp))
        }
    }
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
) {
    var dragging by remember(work.ref, state.track?.id) { mutableStateOf(false) }
    var slider by remember(work.ref, state.track?.id) { mutableFloatStateOf(0f) }
    var queueOpen by rememberSaveable(work.ref.key) { mutableStateOf(false) }
    var chaptersOpen by rememberSaveable(work.ref.key, state.track?.id) { mutableStateOf(false) }
    var subtitlesOpen by rememberSaveable(work.ref.key, state.track?.id, state.track?.subtitle) {
        mutableStateOf(false)
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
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
            OtohaTextButton(onClick = onFavorite, label = if (favorite) "♥ 已收藏" else "♡ 收藏")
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
            PlayerRecord(work = work, isPlaying = state.connected && state.isPlaying)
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
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        Slider(
                            value = if (dragging) slider else if (state.durationMs > 0)
                                (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f,
                            enabled = state.durationMs > 0,
                            modifier = Modifier.semantics { contentDescription = "播放进度" },
                            onValueChange = { dragging = true; slider = it },
                            onValueChangeFinished = {
                                player.seek((slider * state.durationMs).toLong())
                                dragging = false
                            },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                time(if (dragging) (slider * state.durationMs).toLong() else state.positionMs),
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
                        modifier = Modifier.size(64.dp).then(playPress.modifier),
                        interactionSource = playPress.interactionSource,
                    ) {
                        Icon(
                            painterResource(if (state.showPause) R.drawable.ic_player_pause else R.drawable.ic_player_play),
                            contentDescription = if (state.showPause) "暂停" else "播放",
                            modifier = Modifier.size(30.dp),
                        )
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
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OptionMenu(
                        label = "${state.speed.toString().removeSuffix(".0")}×",
                        description = "播放速度",
                        selected = state.speed,
                        options = listOf(.75f to "0.75×", 1f to "1×", 1.25f to "1.25×", 1.5f to "1.5×", 2f to "2×"),
                        onSelect = player::speed,
                        modifier = Modifier.weight(1f),
                    )
                    val sleepLabel = when (sleepTimer) {
                        SleepTimer.Off -> "定时"
                        is SleepTimer.Countdown -> {
                            val remainingMs = (sleepTimer.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0)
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
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        // Cue length can change mid-track without moving the playback controls.
        if (state.track?.subtitle != null) Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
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
            val chapters = chapterTrack.chapters
            val activeChapter = PlayerInfo.activeChapterIndex(chapters, state.positionMs)
            PlayerSection("章节", "${chapters.size}", chaptersOpen, { chaptersOpen = !chaptersOpen }) {
                chapters.forEachIndexed { index, chapter ->
                    val isCurrent = index == activeChapter
                    val colors = MaterialTheme.colorScheme
                    val press = rememberButtonPress()
                    Row(
                        Modifier.fillMaxWidth().then(press.modifier)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isCurrent) colors.surfaceContainer else Color.Transparent)
                            .clickable(
                                enabled = chaptersOpen,
                                interactionSource = press.interactionSource,
                            ) { player.seek(chapter.startMs) }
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
            }
        }
        HorizontalDivider()
        val queuePosition = if (state.tracks.isEmpty()) 0 else state.index + 1
        PlayerSection("播放队列", "$queuePosition / ${state.tracks.size}", queueOpen, { queueOpen = !queueOpen }) {
            state.tracks.forEachIndexed { index, track ->
                val isCurrent = index == state.index
                val colors = MaterialTheme.colorScheme
                val press = rememberButtonPress()
                CopyMenuAnchor(text = track.title, modifier = Modifier.fillMaxWidth()) { openCopyMenu ->
                    Row(
                        Modifier.fillMaxWidth().then(press.modifier).clip(RoundedCornerShape(12.dp))
                            .background(if (isCurrent) colors.surfaceContainer else Color.Transparent)
                            .combinedClickable(
                                enabled = queueOpen,
                                interactionSource = press.interactionSource,
                                indication = ripple(),
                                onClick = { player.select(index) },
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
        }
    }
    if (subtitlesOpen && state.track?.subtitle != null) {
        SubtitleTimelineSheet(
            state = state,
            onPlayCue = if (state.canPlayFromSubtitle) player::playFromSubtitle else null,
            onDismiss = { subtitlesOpen = false },
        )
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
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier,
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
    onFacet: ((FacetValue) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val rows = remember(work, state.track, state.tracks, state.index, state.durationMs) {
        PlayerInfo.infoRows(work, state)
    }
    val tagFacets = remember(work.facets) { PlayerInfo.tagFacets(work) }
    val tagLabels = remember(work.tags) { PlayerInfo.tagLabels(work) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth(),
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
                    WorkTagChips(tagFacets, tagLabels, onFacet, maxWidth = 220.dp)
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
    if (facets.isNotEmpty() && onFacet != null) {
        facets.forEach { facet ->
            WorkFacetChip(label = facet.name, modifier = modifier, onClick = { onFacet(facet) })
        }
    } else {
        val visibleLabels = labels.ifEmpty { facets.map { it.name } }
        visibleLabels.forEach { label -> WorkFacetChip(label = label, modifier = modifier) }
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
    AlertDialog(onDismissRequest = onDismiss, title = { Text("打开 ASMR18 作品") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("作品链接") },
            placeholder = { Text("https://asmr18.fans/allages/rj…/") }, singleLine = true) },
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
