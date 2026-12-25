package com.kmhmubin.kothagolp.ui.screens.details

import com.kmhmubin.kothagolp.provider.MainProvider
import com.kmhmubin.kothagolp.domain.model.ChapterDisplayMode
import com.kmhmubin.kothagolp.domain.model.ChaptersPerPage
import com.kmhmubin.kothagolp.domain.model.PaginationState

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import com.kmhmubin.kothagolp.ui.screens.details.components.DetailsSkeleton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kmhmubin.kothagolp.domain.model.Chapter
import com.kmhmubin.kothagolp.domain.model.Novel
import com.kmhmubin.kothagolp.domain.model.NovelDetails
import com.kmhmubin.kothagolp.domain.model.UserReview
import com.kmhmubin.kothagolp.epub.EpubExportOptions
import com.kmhmubin.kothagolp.recommendation.TagNormalizer
import com.kmhmubin.kothagolp.service.DownloadServiceManager
import com.kmhmubin.kothagolp.service.DownloadState
import com.kmhmubin.kothagolp.ui.components.DuplicateLibraryDialog
import com.kmhmubin.kothagolp.ui.screens.details.components.ActionButtonsRow
import com.kmhmubin.kothagolp.ui.screens.details.components.ChapterItem
import com.kmhmubin.kothagolp.ui.screens.details.components.ChapterListHeader
import com.kmhmubin.kothagolp.ui.screens.details.components.CoverZoomDialog
import com.kmhmubin.kothagolp.ui.screens.details.components.DetailsTabRow
import com.kmhmubin.kothagolp.ui.screens.details.components.DownloadBottomSheet
import com.kmhmubin.kothagolp.ui.screens.details.components.EmptyChaptersMessage
import com.kmhmubin.kothagolp.ui.screens.details.components.EmptyRelatedMessage
import com.kmhmubin.kothagolp.ui.screens.details.components.RelatedGroupHeader
import com.kmhmubin.kothagolp.ui.screens.details.components.RelatedNovelCard
import com.kmhmubin.kothagolp.ui.screens.details.components.EmptyReviewsMessage
import com.kmhmubin.kothagolp.ui.screens.details.components.ErrorContent
import com.kmhmubin.kothagolp.ui.screens.details.components.FastScrollerContainer
import com.kmhmubin.kothagolp.ui.screens.details.components.FloatingScrollButton
import com.kmhmubin.kothagolp.ui.screens.details.components.LoadMoreReviewsButton
import com.kmhmubin.kothagolp.ui.screens.details.components.NovelHeader
import com.kmhmubin.kothagolp.ui.screens.details.components.PaginationControls
import com.kmhmubin.kothagolp.ui.screens.details.components.RelatedNovelRow
import com.kmhmubin.kothagolp.ui.screens.details.components.ReviewCard
import com.kmhmubin.kothagolp.ui.screens.details.components.ReviewsHeader
import com.kmhmubin.kothagolp.ui.screens.details.components.ReviewsLoadingIndicator
import com.kmhmubin.kothagolp.ui.screens.details.components.SelectionModeOverlay
import com.kmhmubin.kothagolp.ui.screens.details.components.StatsRow
import com.kmhmubin.kothagolp.ui.screens.details.components.StatusBottomSheet
import com.kmhmubin.kothagolp.ui.screens.details.components.SynopsisSection
import com.kmhmubin.kothagolp.ui.screens.details.components.TagsRow
import com.kmhmubin.kothagolp.ui.screens.details.components.createSelectionCallbacks
import com.kmhmubin.kothagolp.ui.screens.details.components.createSelectionState
import com.kmhmubin.kothagolp.ui.screens.downloads.DownloadedNovel
import com.kmhmubin.kothagolp.ui.screens.downloads.components.EpubExportDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// ================================================================
// MAIN DETAILS SCREEN
// ================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsScreen(
    novelUrl: String,
    providerName: String,
    onBack: () -> Unit,
    onChapterClick: (chapterUrl: String, novelUrl: String, providerName: String, resume: Boolean) -> Unit,
    onNovelClick: (String, String) -> Unit = { _, _ -> },
    onOpenInWebView: (String, String) -> Unit = { _, _ -> },
    onNavigateToDownloads: () -> Unit = {},
    onNavigateToTagExplorer: (TagNormalizer.TagCategory) -> Unit = {},
    onNavigateToMigration: ((novelUrl: String, sourceName: String) -> Unit)? = null,
    onNavigateToGlobalSearch: ((query: String) -> Unit)? = null,
    onNavigateToNotes: ((novelUrl: String) -> Unit)? = null,
    viewModel: DetailsViewModel = viewModel()
) {
    val showCoverOptions by viewModel.showCoverOptions.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadState by DownloadServiceManager.downloadState.collectAsStateWithLifecycle()
    val epubExportState by viewModel.epubExportState.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    uiState.duplicateWarning?.let { warning ->
        DuplicateLibraryDialog(
            target = warning.target,
            duplicates = warning.duplicates,
            onViewExisting = { duplicate ->
                viewModel.dismissDuplicateWarning()
                onNovelClick(duplicate.novel.url, duplicate.novel.apiName)
            },
            onAddAnyway = { viewModel.addDuplicateAnyway() },
            onDismiss = { viewModel.dismissDuplicateWarning() },
            onMigrate = { from -> viewModel.migrateToSource(from) }
        )
    }

    val isDownloadingThisNovel = downloadState.isActive && downloadState.novelUrl == novelUrl
    val filteredChapters = uiState.filteredChapters
    val displayedChapters = uiState.displayedChapters

    // EPUB export state
    var showEpubExportDialog by rememberSaveable { mutableStateOf(false) }
    var epubExportOptions by remember { mutableStateOf(EpubExportOptions()) }
    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }

    // Initialize exporter
    LaunchedEffect(Unit) {
        viewModel.initializeExporter(context)
    }

    // File picker launcher for EPUB export
    val epubFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/epub+zip")
    ) { uri ->
        if (uri != null) {
            pendingExportUri = uri
            showEpubExportDialog = true
        }
    }

    // Handle back press in selection mode
    BackHandler(enabled = uiState.isSelectionMode) {
        viewModel.disableSelectionMode()
    }

    // Load novel on first composition
    LaunchedEffect(novelUrl, providerName) {
        viewModel.loadNovel(novelUrl, providerName)
    }

    // Returning from the reader: refresh the per-chapter "N%" progress hints.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshChapterProgress()
    }

    // Reset scroll position when page changes in paginated mode
    LaunchedEffect(uiState.paginationState.currentPage, uiState.chapterDisplayMode) {
        if (uiState.chapterDisplayMode == ChapterDisplayMode.PAGINATED &&
            uiState.selectedTab == DetailsTab.CHAPTERS
        ) {
            val headerCount = calculateHeaderItemCount(uiState)
            listState.scrollToItem(headerCount)
        }
    }

    // Dialogs and Bottom Sheets (includes CoverOptionsBottomSheet)
    DetailsDialogs(
        uiState = uiState,
        downloadState = downloadState,
        viewModel = viewModel,
        context = context,
        novelUrl = novelUrl,
        showCoverOptions = showCoverOptions
    )

    // EPUB Export Dialog
    if (showEpubExportDialog && uiState.novelDetails != null) {
        val downloadedNovel = DownloadedNovel(
            novelUrl = novelUrl,
            novelName = uiState.novelDetails!!.name,
            coverUrl = uiState.novelDetails!!.posterUrl,
            sourceName = providerName,
            downloadedChapters = viewModel.getDownloadedChapterCount()
        )

        EpubExportDialog(
            novel = downloadedNovel,
            exportState = epubExportState,
            options = epubExportOptions,
            onOptionsChange = { epubExportOptions = it },
            onExport = {
                pendingExportUri?.let { uri ->
                    scope.launch {
                        viewModel.exportNovelToEpub(uri, epubExportOptions)
                    }
                }
            },
            onDismiss = {
                showEpubExportDialog = false
                pendingExportUri = null
                viewModel.resetExportState()
                epubExportOptions = EpubExportOptions()
            },
            onShare = {
                pendingExportUri?.let { uri ->
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/epub+zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share EPUB"))
                }
            }
        )
    }

    // Main content
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        when {
            uiState.isLoading && !uiState.isRefreshing -> {
                DetailsSkeleton(onBack = onBack)
            }

            uiState.error != null && uiState.novelDetails == null -> {
                ErrorContent(
                    error = uiState.error!!,
                    onRetry = if (MainProvider.getProvider(providerName) != null) {
                        { viewModel.loadNovel(novelUrl, providerName) }
                    } else null,
                    onBack = onBack,
                    // Library book whose source died with no cached copy: still migratable
                    onMigrate = if (uiState.isFavorite && onNavigateToMigration != null) {
                        { onNavigateToMigration(novelUrl, providerName) }
                    } else null
                )
            }

            else -> {
                uiState.novelDetails?.let { details ->
                    Box(modifier = Modifier.fillMaxSize()) {
                        PullToRefreshBox(
                            isRefreshing = uiState.isRefreshing,
                            onRefresh = { viewModel.refresh() },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            // Wrap in FastScrollerContainer for scroll mode in chapters tab
                            val usesFastScroller = uiState.selectedTab == DetailsTab.CHAPTERS &&
                                    uiState.chapterDisplayMode == ChapterDisplayMode.SCROLL &&
                                    filteredChapters.size > 20

                            if (usesFastScroller) {
                                FastScrollerContainer(
                                    listState = listState,
                                    totalItems = filteredChapters.size
                                ) {
                                    DetailsContent(
                                        listState = listState,
                                        uiState = uiState,
                                        details = details,
                                        filteredChapters = filteredChapters,
                                        displayedChapters = displayedChapters,
                                        isDownloadingThisNovel = isDownloadingThisNovel,
                                        downloadProgress = downloadState.progressPercent,
                                        novelUrl = novelUrl,
                                        providerName = providerName,
                                        onBack = onBack,
                                        onChapterClick = onChapterClick,
                                        onNovelClick = onNovelClick,
                                        onOpenInWebView = onOpenInWebView,
                                        onNavigateToDownloads = onNavigateToDownloads,
                                        onNavigateToTagExplorer = onNavigateToTagExplorer,
                                        onNavigateToMigration = onNavigateToMigration,
                                        onNavigateToGlobalSearch = onNavigateToGlobalSearch,
                                        onNavigateToNotes = onNavigateToNotes,
                                        onExportEpub = {
                                            if (viewModel.hasDownloadedChapters()) {
                                                epubFilePicker.launch(viewModel.generateEpubFileName())
                                            } else {
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "No downloaded chapters to export",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        },
                                        onHapticFeedback = { type ->
                                            haptic.performHapticFeedback(type)
                                        },
                                        onTabSelected = { viewModel.selectTab(it) },
                                        viewModel = viewModel,
                                        scope = scope
                                    )
                                }
                            } else {
                                DetailsContent(
                                    listState = listState,
                                    uiState = uiState,
                                    details = details,
                                    filteredChapters = filteredChapters,
                                    displayedChapters = displayedChapters,
                                    isDownloadingThisNovel = isDownloadingThisNovel,
                                    downloadProgress = downloadState.progressPercent,
                                    novelUrl = novelUrl,
                                    providerName = providerName,
                                    onBack = onBack,
                                    onChapterClick = onChapterClick,
                                    onNovelClick = onNovelClick,
                                    onOpenInWebView = onOpenInWebView,
                                    onNavigateToDownloads = onNavigateToDownloads,
                                    onNavigateToTagExplorer = onNavigateToTagExplorer,
                                    onNavigateToGlobalSearch = onNavigateToGlobalSearch,
                                    onNavigateToNotes = onNavigateToNotes,
                                    onExportEpub = {
                                        if (viewModel.hasDownloadedChapters()) {
                                            epubFilePicker.launch(viewModel.generateEpubFileName())
                                        } else {
                                            android.widget.Toast.makeText(
                                                context,
                                                "No downloaded chapters to export",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    onHapticFeedback = { type ->
                                        haptic.performHapticFeedback(type)
                                    },
                                    onTabSelected = { viewModel.selectTab(it) },
                                    viewModel = viewModel,
                                    scope = scope
                                )
                            }
                        }

                        // Selection mode overlay (only in chapters tab)
                        if (uiState.isSelectionMode && uiState.selectedTab == DetailsTab.CHAPTERS) {
                            SelectionModeOverlay(
                                isVisible = true,
                                selectionState = createSelectionState(
                                    selectedCount = uiState.selectedChapters.size,
                                    totalCount = filteredChapters.size,
                                    selectedNotDownloadedCount = uiState.selectedNotDownloadedCount,
                                    selectedDownloadedCount = uiState.selectedDownloadedCount,
                                    selectedUnreadCount = uiState.selectedUnreadCount,
                                    selectedReadCount = uiState.selectedReadCount,
                                    isDownloadActive = downloadState.isActive
                                ),
                                callbacks = createSelectionCallbacks(
                                    onSelectAll = { viewModel.selectAll() },
                                    onSelectAllUnread = { viewModel.selectAllUnread() },
                                    onSelectAllNotDownloaded = { viewModel.selectAllNotDownloaded() },
                                    onSelectAbove = { viewModel.selectAbove() },
                                    onSelectBelow = { viewModel.selectBelow() },
                                    onDeselectAll = { viewModel.deselectAll() },
                                    onInvertSelection = { viewModel.invertSelection() },
                                    onCancel = { viewModel.disableSelectionMode() },
                                    onDownload = { viewModel.downloadSelected(context) },
                                    onDelete = { viewModel.deleteSelectedDownloads() },
                                    onMarkAsRead = { viewModel.markSelectedAsRead() },
                                    onMarkAsUnread = { viewModel.markSelectedAsUnread() },
                                    onMarkAsLastRead = { viewModel.setAsLastReadAndMarkPrevious() }
                                )
                            )
                        }

                        // Floating scroll to last read button (only in chapters tab, scroll mode)
                        if (uiState.selectedTab == DetailsTab.CHAPTERS &&
                            uiState.chapterDisplayMode == ChapterDisplayMode.SCROLL &&
                            !uiState.isSelectionMode
                        ) {
                            FloatingScrollButtonContainer(
                                uiState = uiState,
                                filteredChapters = filteredChapters,
                                listState = listState,
                                scope = scope
                            )
                        }

                        // Scroll to top FAB
                        ScrollToTopFab(
                            listState = listState,
                            uiState = uiState,
                            scope = scope
                        )
                    }
                }
            }
        }
    }
}

// ================================================================
// SCROLL TO TOP FAB
// ================================================================

@Composable
private fun ScrollToTopFab(
    listState: LazyListState,
    uiState: DetailsUiState,
    scope: CoroutineScope
) {
    val showScrollToTop by remember {
        derivedStateOf {
            uiState.selectedTab == DetailsTab.CHAPTERS &&
                    uiState.chapterDisplayMode == ChapterDisplayMode.SCROLL &&
                    listState.firstVisibleItemIndex > 10 &&
                    !uiState.isSelectionMode
        }
    }

    AnimatedVisibility(
        visible = showScrollToTop,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomStart
        ) {
            FloatingActionButton(
                onClick = {
                    scope.launch {
                        listState.animateScrollToItem(0)
                    }
                },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                elevation = FloatingActionButtonDefaults.elevation(4.dp),
                modifier = Modifier
                    .padding(16.dp)
                    .navigationBarsPadding()
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = "Scroll to top"
                )
            }
        }
    }
}

// ================================================================
// DIALOGS AND BOTTOM SHEETS CONTAINER
// ================================================================

@Composable
private fun DetailsDialogs(
    uiState: DetailsUiState,
    downloadState: DownloadState,
    viewModel: DetailsViewModel,
    context: android.content.Context,
    novelUrl: String,
    showCoverOptions: Boolean
) {
    // Image picker launcher for cover change
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.updateCustomCover(context, it)
        }
    }

    // Cover zoom dialog with cover change capabilities
    if (uiState.showCoverZoom && uiState.novelDetails?.posterUrl != null) {
        CoverZoomDialog(
            imageUrl = uiState.novelDetails.posterUrl!!,
            title = uiState.novelDetails.name,
            onDismiss = { viewModel.hideCoverZoom() },
            onChangeCover = {
                imagePickerLauncher.launch("image/*")
            },
            onResetCover = {
                viewModel.resetToOriginalCover(context)
            }
        )
    }

    // Download menu bottom sheet
    if (uiState.showDownloadMenu) {
        val totalChapters = uiState.novelDetails?.chapters?.size ?: 0
        val downloadedCount = uiState.downloadedChapters.size
        val undownloadedCount = (totalChapters - downloadedCount).coerceAtLeast(0)

        val unreadCount = uiState.novelDetails?.chapters?.count { chapter ->
            !uiState.readChapters.contains(chapter.url) &&
                    !uiState.downloadedChapters.contains(chapter.url)
        } ?: 0

        DownloadBottomSheet(
            novelUrl = novelUrl,
            isDownloading = downloadState.isActive,
            isPaused = downloadState.isPaused,
            downloadProgress = downloadState.progressPercent,
            currentProgress = downloadState.currentProgress,
            totalChapters = downloadState.totalChapters,
            totalChapterCount = totalChapters,
            undownloadedCount = undownloadedCount,
            unreadCount = unreadCount,
            downloadSpeed = downloadState.formattedSpeed,
            estimatedTime = downloadState.estimatedTimeRemaining,
            activeNovelUrl = downloadState.novelUrl,
            activeNovelName = downloadState.novelName,
            activeChapterName = downloadState.currentChapterName,
            queuedDownloads = downloadState.queuedDownloads,
            onDismiss = { viewModel.hideDownloadMenu() },
            onDownloadAll = { viewModel.downloadAll(context) },
            onDownloadNext = { count -> viewModel.downloadNextN(context, count) },
            onDownloadUnread = { viewModel.downloadUnread(context) },
            onSelectChapters = {
                viewModel.hideDownloadMenu()
                viewModel.enableSelectionMode()
            },
            onPause = { DownloadServiceManager.pauseDownload() },
            onResume = { DownloadServiceManager.resumeDownload() },
            onCancel = { DownloadServiceManager.cancelDownload() },
            onRemoveFromQueue = { url -> DownloadServiceManager.removeFromQueue(url) },
            onClearQueue = { DownloadServiceManager.clearQueue() }
        )
    }

    // Status menu bottom sheet
    if (uiState.showStatusMenu) {
        StatusBottomSheet(
            currentStatus = uiState.readingStatus,
            onStatusSelected = { viewModel.updateReadingStatus(it) },
            onDismiss = { viewModel.hideStatusMenu() }
        )
    }
}

// ================================================================
// MAIN CONTENT WITH STICKY TABS
// ================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsContent(
    listState: LazyListState,
    uiState: DetailsUiState,
    details: NovelDetails,
    filteredChapters: List<Chapter>,
    displayedChapters: List<Chapter>,
    isDownloadingThisNovel: Boolean,
    downloadProgress: Float,
    novelUrl: String,
    providerName: String,
    onBack: () -> Unit,
    onChapterClick: (chapterUrl: String, novelUrl: String, providerName: String, resume: Boolean) -> Unit,
    onNovelClick: (String, String) -> Unit,
    onOpenInWebView: (String, String) -> Unit,
    onNavigateToDownloads: () -> Unit,
    onExportEpub: () -> Unit,
    onHapticFeedback: (HapticFeedbackType) -> Unit,
    onTabSelected: (DetailsTab) -> Unit,
    onNavigateToTagExplorer: (TagNormalizer.TagCategory) -> Unit = {},
    onNavigateToMigration: ((novelUrl: String, sourceName: String) -> Unit)? = null,
    onNavigateToGlobalSearch: ((query: String) -> Unit)? = null,
    onNavigateToNotes: ((novelUrl: String) -> Unit)? = null,
    viewModel: DetailsViewModel,
    scope: CoroutineScope
) {
    val context = LocalContext.current

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            bottom = if (uiState.isSelectionMode) 200.dp else 0.dp
        )
    ) {
        // ============================================================
        // HEADER SECTION (scrolls normally)
        // ============================================================

        // Header with cover and info
        item(key = "header") {
            NovelHeader(
                details = details,
                providerName = providerName,
                isFavorite = uiState.isFavorite,
                readingStatus = uiState.readingStatus,
                readProgress = uiState.readProgress,
                onBack = onBack,
                onToggleFavorite = { viewModel.toggleFavorite() },
                onStatusClick = { viewModel.showStatusMenu() },
                onCoverClick = { viewModel.showCoverZoom() },
                onShare = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, details.name)
                        putExtra(Intent.EXTRA_TEXT, "${details.name}\n${details.url}")
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share novel"))
                },
                onOpenInWebView = {
                    onOpenInWebView(providerName, details.url)
                },
                onExportEpub = onExportEpub,
                onMigrate = if (uiState.isFavorite) {
                    { onNavigateToMigration?.invoke(novelUrl, providerName) }
                } else null,
                onNavigateToNotes = onNavigateToNotes?.let { nav -> { nav(novelUrl) } }
            )
            // Note: CoverOptionsBottomSheet is now handled in DetailsDialogs
        }

        // Action buttons
        item(key = "actions") {
            ActionButtonsRow(
                hasStartedReading = uiState.hasStartedReading,
                lastReadChapterName = uiState.lastReadChapterName,
                isDownloading = isDownloadingThisNovel,
                downloadProgress = downloadProgress,
                onRead = {
                    val chapterUrl = viewModel.getChapterToOpen()
                    if (chapterUrl != null) {
                        onChapterClick(chapterUrl, novelUrl, providerName, true)
                    }
                },
                onDownload = { viewModel.showDownloadMenu() },
                onViewDownloads = onNavigateToDownloads,
                onFindOnOtherSources = onNavigateToGlobalSearch?.let { navigate ->
                    { navigate(details.name) }
                }
            )
        }

        // Stats row
        item(key = "stats") {
            StatsRow(
                chapterCount = details.chapters.size,
                readCount = uiState.readChapters.size,
                downloadedCount = uiState.downloadedCount,
                rating = details.rating,
                peopleVoted = details.peopleVoted,
                views = details.views,
                providerName = providerName
            )
        }

        // Synopsis
        val synopsis = details.synopsis
        if (!synopsis.isNullOrBlank()) {
            item(key = "synopsis") {
                SynopsisSection(
                    synopsis = synopsis,
                    isExpanded = uiState.isSynopsisExpanded,
                    onToggle = { viewModel.toggleSynopsis() }
                )
            }
        }

        // Tags
        val tags = details.tags
        if (!tags.isNullOrEmpty()) {
            item(key = "tags") {
                TagsRow(
                    tags = tags,
                    onTagClick = { tagName ->
                        // Convert tag string to TagCategory
                        val tagCategory = com.kmhmubin.kothagolp.recommendation.TagNormalizer.normalize(tagName)
                        if (tagCategory != null) {
                            // Navigate to tag explorer
                            onNavigateToTagExplorer(tagCategory)
                        }
                    }
                )
            }
        }

        // ============================================================
        // STICKY TAB BAR
        // ============================================================

        stickyHeader(key = "tabs") {
            DetailsTabRow(
                modifier = Modifier.statusBarsPadding(),
                selectedTab = uiState.selectedTab,
                onTabSelected = onTabSelected,
                chapterCount = details.chapters.size,
                relatedCount = uiState.relatedTabBadge?.toIntOrNull() ?: (if (uiState.isRelatedFetching) -1 else 0),
                reviewCount = uiState.reviews.size,
                hasReviewsSupport = uiState.hasReviewsSupport
            )
        }

        // ============================================================
        // TAB CONTENT
        // ============================================================

        when (uiState.selectedTab) {
            DetailsTab.CHAPTERS -> {
                chaptersTabContent(
                    uiState = uiState,
                    filteredChapters = filteredChapters,
                    displayedChapters = displayedChapters,
                    novelUrl = novelUrl,
                    providerName = providerName,
                    onChapterClick = onChapterClick,
                    onHapticFeedback = onHapticFeedback,
                    viewModel = viewModel,
                    scope = scope,
                    listState = listState,
                    context = context
                )
            }

            DetailsTab.RELATED -> {
                relatedTabContent(
                    relatedNovels = uiState.relatedNovels,
                    relatedSuggestions = uiState.relatedSuggestions,
                    isRelatedFetching = uiState.isRelatedFetching,
                    onNovelClick = onNovelClick
                )
            }

            DetailsTab.REVIEWS -> {
                reviewsTabContent(
                    reviews = uiState.reviews,
                    isLoading = uiState.isLoadingReviews,
                    hasMore = uiState.hasMoreReviews,
                    showSpoilers = uiState.showSpoilers,
                    onLoadMore = { viewModel.loadMoreReviews() },
                    onToggleSpoilers = { viewModel.toggleSpoilers() }
                )
            }
        }

        // Bottom padding
        item(key = "bottom_spacer") {
            Spacer(
                modifier = Modifier
                    .height(100.dp)
                    .navigationBarsPadding()
            )
        }
    }
}

// ================================================================
// CHAPTERS TAB CONTENT (LazyListScope extension)
// ================================================================

private fun androidx.compose.foundation.lazy.LazyListScope.chaptersTabContent(
    uiState: DetailsUiState,
    filteredChapters: List<Chapter>,
    displayedChapters: List<Chapter>,
    novelUrl: String,
    providerName: String,
    onChapterClick: (chapterUrl: String, novelUrl: String, providerName: String, resume: Boolean) -> Unit,
    onHapticFeedback: (HapticFeedbackType) -> Unit,
    viewModel: DetailsViewModel,
    scope: CoroutineScope,
    listState: LazyListState,
    context: android.content.Context
) {
    // Chapter list header with filters and display options
    item(key = "chapter_header") {
        ChapterListHeader(
            chapterCount = uiState.novelDetails?.chapters?.size ?: 0,
            filteredCount = filteredChapters.size,
            isDescending = uiState.isChapterSortDescending,
            isSelectionMode = uiState.isSelectionMode,
            currentFilter = uiState.chapterFilter,
            isSearchActive = uiState.isSearchActive,
            searchQuery = uiState.chapterSearchQuery,
            unreadCount = uiState.unreadCount,
            downloadedCount = uiState.downloadedCount,
            notDownloadedCount = uiState.notDownloadedCount,
            displayMode = uiState.chapterDisplayMode,
            paginationState = uiState.paginationState,
            onToggleSort = { viewModel.toggleChapterSort() },
            onFilterChange = { viewModel.setChapterFilter(it) },
            onToggleSearch = { viewModel.toggleSearch() },
            onSearchQueryChange = { viewModel.setChapterSearchQuery(it) },
            onEnableSelection = { viewModel.enableSelectionMode() },
            onDisplayModeChange = { viewModel.setChapterDisplayMode(it) },
            onChaptersPerPageChange = { viewModel.setChaptersPerPage(it) },
            onJumpToFirstUnread = {
                scope.launch {
                    val index = viewModel.jumpToFirstUnread()
                    if (uiState.chapterDisplayMode == ChapterDisplayMode.SCROLL && index != null) {
                        val headerCount = calculateHeaderItemCount(uiState)
                        listState.animateScrollToItem(headerCount + index)
                    }
                }
            },
            onJumpToLastRead = {
                scope.launch {
                    val index = viewModel.jumpToLastRead()
                    if (uiState.chapterDisplayMode == ChapterDisplayMode.SCROLL && index != null) {
                        val headerCount = calculateHeaderItemCount(uiState)
                        listState.animateScrollToItem(headerCount + index)
                    }
                }
            }
        )
    }

    // Pagination controls (top) for paginated mode
    if (uiState.chapterDisplayMode == ChapterDisplayMode.PAGINATED && filteredChapters.isNotEmpty()) {
        item(key = "pagination_top") {
            PaginationControls(
                paginationState = uiState.paginationState,
                totalChapters = filteredChapters.size,
                onPageChange = { viewModel.setCurrentPage(it) }
            )
        }
    }

    // Chapter list or empty message
    if (displayedChapters.isEmpty()) {
        item(key = "empty_chapters") {
            EmptyChaptersMessage(
                filter = uiState.chapterFilter,
                hasSearch = uiState.chapterSearchQuery.isNotBlank()
            )
        }
    } else {
        itemsIndexed(
            items = displayedChapters,
            key = { index, chapter -> "chapter_${index}_${chapter.url}" },
            contentType = { _, _ -> "chapter" }
        ) { displayIndex, chapter ->
            val actualIndex = when (uiState.chapterDisplayMode) {
                ChapterDisplayMode.SCROLL -> displayIndex
                ChapterDisplayMode.PAGINATED -> {
                    uiState.paginationState.getPageRange(filteredChapters.size).first + displayIndex
                }
            }

            val isRead = uiState.readChapters.contains(chapter.url)
            val isDownloaded = uiState.downloadedChapters.contains(chapter.url)

            // Memoize callbacks so ChapterItem receives stable references.
            // Without this, ChapterItem recomposes on every uiState change because
            // new lambda instances are always seen as "changed" params.
            val onTap = remember(chapter.url, uiState.isSelectionMode, actualIndex) {
                {
                    if (uiState.isSelectionMode) {
                        onHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.toggleChapterSelection(actualIndex, chapter.url)
                    } else {
                        onChapterClick(chapter.url, novelUrl, providerName, false)
                    }
                }
            }
            val onLongPress = remember(chapter.url, uiState.isSelectionMode, actualIndex) {
                {
                    onHapticFeedback(HapticFeedbackType.LongPress)
                    if (uiState.isSelectionMode) {
                        viewModel.selectRange(actualIndex)
                    } else {
                        viewModel.enableSelectionMode(chapter.url)
                    }
                }
            }
            val onSwipeToRead = remember(chapter.url, isRead) {
                { viewModel.toggleChapterReadStatus(chapter.url, isRead) }
            }
            val onSwipeToDownload = remember(chapter.url, isDownloaded) {
                {
                    if (isDownloaded) viewModel.deleteChapterDownload(chapter.url)
                    else viewModel.downloadSingleChapter(context, chapter)
                }
            }

            ChapterItem(
                chapter = chapter,
                index = actualIndex,
                isRead = isRead,
                isDownloaded = isDownloaded,
                isLastRead = chapter.url == uiState.lastReadChapterUrl,
                isSelectionMode = uiState.isSelectionMode,
                isSelected = uiState.selectedChapters.contains(chapter.url),
                progressPercent = uiState.chapterProgress[chapter.url],
                onTap = onTap,
                onLongPress = onLongPress,
                onSwipeToRead = onSwipeToRead,
                onSwipeToDownload = onSwipeToDownload
            )
        }
    }

    // Pagination controls (bottom) for paginated mode
    if (uiState.chapterDisplayMode == ChapterDisplayMode.PAGINATED && filteredChapters.isNotEmpty()) {
        item(key = "pagination_bottom") {
            PaginationControls(
                paginationState = uiState.paginationState,
                totalChapters = filteredChapters.size,
                onPageChange = { viewModel.setCurrentPage(it) }
            )
        }
    }
}

// ================================================================
// RELATED TAB CONTENT (LazyListScope extension)
// ================================================================

private fun androidx.compose.foundation.lazy.LazyListScope.relatedTabContent(
    relatedNovels: List<Novel>,
    relatedSuggestions: List<RelatedSuggestion>,
    isRelatedFetching: Boolean,
    onNovelClick: (novelUrl: String, providerName: String) -> Unit
) {
    val hasAnything = relatedNovels.isNotEmpty() || relatedSuggestions.isNotEmpty()

    if (!hasAnything && isRelatedFetching) {
        item(key = "related_loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(48.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
            }
        }
        return
    }

    if (!hasAnything) {
        item(key = "empty_related") { EmptyRelatedMessage() }
        return
    }

    // Legacy scraped related (from provider API, not keyword search) shown as flat rows
    if (relatedNovels.isNotEmpty() && relatedSuggestions.none { it is RelatedSuggestion.Success && it.keyword == "From Source" }) {
        item(key = "related_header_source") {
            RelatedGroupHeader(keyword = "From Source")
        }
        val rows = relatedNovels.chunked(2)
        itemsIndexed(
            items = rows,
            key = { index, _ -> "related_source_row_$index" },
            contentType = { _, _ -> "related_row" }
        ) { _, rowNovels ->
            RelatedNovelRow(novels = rowNovels, onNovelClick = onNovelClick)
        }
    }

    // Keyword suggestion groups — each as horizontal LazyRow
    relatedSuggestions.forEachIndexed { groupIndex, suggestion ->
        when (suggestion) {
            is RelatedSuggestion.Loading -> {
                item(key = "related_loading_$groupIndex") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        androidx.compose.material3.Text(
                            text = "\"${suggestion.keyword}\"",
                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            is RelatedSuggestion.Success -> {
                item(key = "related_header_$groupIndex") {
                    RelatedGroupHeader(keyword = suggestion.keyword)
                }
                item(key = "related_row_$groupIndex") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = suggestion.novels,
                            key = { it.url },
                            contentType = { "related_card" }
                        ) { novel ->
                            Box(modifier = Modifier.width(140.dp)) {
                                RelatedNovelCard(
                                    novel = novel,
                                    onClick = { onNovelClick(novel.url, novel.apiName) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ================================================================
// REVIEWS TAB CONTENT (LazyListScope extension)
// ================================================================

private fun androidx.compose.foundation.lazy.LazyListScope.reviewsTabContent(
    reviews: List<UserReview>,
    isLoading: Boolean,
    hasMore: Boolean,
    showSpoilers: Boolean,
    onLoadMore: () -> Unit,
    onToggleSpoilers: () -> Unit
) {
    item(key = "reviews_header") {
        ReviewsHeader(
            reviewCount = reviews.size,
            showSpoilers = showSpoilers,
            onToggleSpoilers = onToggleSpoilers
        )
    }

    if (reviews.isEmpty() && !isLoading) {
        item(key = "empty_reviews") {
            EmptyReviewsMessage()
        }
    } else {
        itemsIndexed(
            items = reviews,
            key = { index, review -> "review_${index}_${review.username}_${review.time}" },
            contentType = { _, _ -> "review" }
        ) { _, review ->
            ReviewCard(
                review = review,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
    }

    if (isLoading) {
        item(key = "reviews_loading") {
            ReviewsLoadingIndicator()
        }
    }

    if (!isLoading && hasMore && reviews.isNotEmpty()) {
        item(key = "reviews_load_more") {
            LoadMoreReviewsButton(onClick = onLoadMore)
        }
    }
}

// ================================================================
// FLOATING SCROLL BUTTON CONTAINER
// ================================================================

@Composable
private fun FloatingScrollButtonContainer(
    uiState: DetailsUiState,
    filteredChapters: List<Chapter>,
    listState: LazyListState,
    scope: CoroutineScope
) {
    val showButton = uiState.hasStartedReading &&
            uiState.lastReadChapterIndex >= 0 &&
            !uiState.isSelectionMode &&
            uiState.chapterDisplayMode == ChapterDisplayMode.SCROLL

    if (showButton) {
        val lastReadInFiltered = filteredChapters.indexOfFirst {
            it.url == uiState.lastReadChapterUrl
        }

        if (lastReadInFiltered >= 0) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomEnd
            ) {
                FloatingScrollButton(
                    onClick = {
                        scope.launch {
                            val headerItemCount = calculateHeaderItemCount(uiState)
                            listState.animateScrollToItem(headerItemCount + lastReadInFiltered)
                        }
                    },
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(16.dp)
                )
            }
        }
    }
}

/**
 * Calculate the number of items before chapters in the LazyColumn
 */
private fun calculateHeaderItemCount(uiState: DetailsUiState): Int {
    var count = 1 // header
    count++ // actions
    count++ // stats
    if (!uiState.novelDetails?.synopsis.isNullOrBlank()) count++ // synopsis
    if (!uiState.novelDetails?.tags.isNullOrEmpty()) count++ // tags
    count++ // sticky tabs
    count++ // chapter header

    if (uiState.chapterDisplayMode == ChapterDisplayMode.PAGINATED &&
        (uiState.filteredChapters.isNotEmpty())
    ) {
        count++ // pagination_top
    }

    return count
}
