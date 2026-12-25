package com.kmhmubin.kothagolp.data.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import com.kmhmubin.kothagolp.data.backup.lnreader.LNReaderBackupConverter
import com.kmhmubin.kothagolp.data.backup.quicknovel.QuickNovelBackupConverter
import androidx.room.withTransaction
import com.kmhmubin.kothagolp.data.local.NovelDatabase
import com.kmhmubin.kothagolp.data.local.PreferencesManager
import com.kmhmubin.kothagolp.data.local.entity.BookmarkEntity
import com.kmhmubin.kothagolp.data.local.entity.HistoryEntity
import com.kmhmubin.kothagolp.data.local.entity.LibraryEntity
import com.kmhmubin.kothagolp.data.local.entity.ReadChapterEntity
import com.kmhmubin.kothagolp.data.local.entity.ReadingStatsEntity
import com.kmhmubin.kothagolp.data.local.entity.ReadingStreakEntity
import com.kmhmubin.kothagolp.domain.model.AppSettings
import com.kmhmubin.kothagolp.domain.model.DisplayMode
import com.kmhmubin.kothagolp.domain.model.FontFamily
import com.kmhmubin.kothagolp.domain.model.FontWeight
import com.kmhmubin.kothagolp.domain.model.GridColumns
import com.kmhmubin.kothagolp.domain.model.LibraryFilter
import com.kmhmubin.kothagolp.domain.model.LibrarySortOrder
import com.kmhmubin.kothagolp.domain.model.MaxWidth
import com.kmhmubin.kothagolp.domain.model.PageAnimation
import com.kmhmubin.kothagolp.domain.model.ProgressStyle
import com.kmhmubin.kothagolp.domain.model.RatingFormat
import com.kmhmubin.kothagolp.domain.model.ReaderSettings
import com.kmhmubin.kothagolp.domain.model.ReaderTheme
import com.kmhmubin.kothagolp.domain.model.ReadingDirection
import com.kmhmubin.kothagolp.domain.model.ReadingStatus
import com.kmhmubin.kothagolp.domain.model.ScrollMode
import com.kmhmubin.kothagolp.domain.model.TapAction
import com.kmhmubin.kothagolp.domain.model.TapZoneConfig
import com.kmhmubin.kothagolp.domain.model.TextAlign
import com.kmhmubin.kothagolp.domain.model.ThemeMode
import com.kmhmubin.kothagolp.domain.model.UiDensity
import com.kmhmubin.kothagolp.domain.model.VolumeKeyDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupManager(
    private val context: Context,
    private val database: NovelDatabase,
    private val preferencesManager: PreferencesManager
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    // QuickNovel backup converter
    private val quickNovelConverter = QuickNovelBackupConverter()

    // LNReader backup converter (zip, not plain JSON — detected/handled separately)
    private val lnReaderConverter = LNReaderBackupConverter()

    // ================================================================
    // CREATE BACKUP
    // ================================================================

    /**
     * Create a complete backup of all app data
     */
    suspend fun createBackup(selection: BackupSelection = BackupSelection()): BackupData =
        withContext(Dispatchers.IO) {
        val libraryDao = database.libraryDao()
        val bookmarkDao = database.bookmarkDao()
        val historyDao = database.historyDao()
        val statsDao = database.statsDao()

        BackupData(
            version = BackupData.CURRENT_VERSION,
            createdAt = System.currentTimeMillis(),
            appVersion = getAppVersion(),
            deviceInfo = getDeviceInfo(),
            library = if (selection.includeLibrary) {
                // getAllForSync: tombstones must travel with the payload
                libraryDao.getAllForSync().map { it.toBackup() }
            } else {
                emptyList()
            },
            bookmarks = if (selection.includeBookmarks) {
                bookmarkDao.getAll().map { it.toBackup() }
            } else {
                emptyList()
            },
            history = if (selection.includeHistory) {
                historyDao.getAll().map { it.toBackup() }
            } else {
                emptyList()
            },
            readChapters = if (selection.includeHistory) {
                historyDao.getAllReadChapters().map { it.toBackup() }
            } else {
                emptyList()
            },
            readingStats = if (selection.includeStatistics) {
                statsDao.getAllStats().map { it.toBackup() }
            } else {
                emptyList()
            },
            readingStreak = if (selection.includeStatistics) {
                statsDao.getStreak()?.toBackup()
            } else {
                null
            },
            appSettings = if (selection.includeSettings) {
                preferencesManager.appSettings.value.toBackup(
                    preferencesManager.getAppSettingsUpdatedAt()
                )
            } else {
                null
            },
            readerSettings = if (selection.includeSettings) {
                preferencesManager.readerSettings.value.toBackup(
                    preferencesManager.getReaderSettingsUpdatedAt()
                )
            } else {
                null
            },
            textReplacements = if (selection.includeSettings) {
                preferencesManager.getAllTextReplacements()
            } else {
                emptyList()
            }
        )
    }

    /**
     * Export backup to JSON string
     */
    suspend fun exportToJson(selection: BackupSelection = BackupSelection()): String =
        withContext(Dispatchers.IO) {
        val backup = createBackup(selection)
        json.encodeToString(backup)
    }

    /**
     * Export backup to a URI (file)
     */
    suspend fun exportToUri(
        uri: Uri,
        selection: BackupSelection = BackupSelection()
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val backupJson = exportToJson(selection)
            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                outputStream.write(backupJson.toByteArray(Charsets.UTF_8))
            } ?: return@withContext Result.failure(Exception("Could not open output stream"))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Generate suggested backup filename
     */
    fun generateBackupFileName(): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.getDefault())
        val date = dateFormat.format(Date())
        return "kothagolp_backup_$date.${BackupData.FILE_EXTENSION}"
    }

    // ================================================================
    // RESTORE BACKUP
    // ================================================================

    /**
     * Parse backup metadata without fully restoring
     * Supports both Kothagolp and QuickNovel formats
     */
    suspend fun parseBackupMetadata(uri: Uri): Result<BackupMetadata> = withContext(Dispatchers.IO) {
        try {
            // LNReader backups are a zip, not text — must be checked before any text read.
            if (lnReaderConverter.isLNReaderBackup(context, uri)) {
                val converted = lnReaderConverter.convert(context, uri)
                return@withContext Result.success(BackupMetadata(
                    version = converted.version,
                    createdAt = converted.createdAt,
                    appVersion = "LNReader Import",
                    deviceInfo = converted.deviceInfo,
                    libraryCount = converted.library.size,
                    bookmarkCount = converted.bookmarks.size,
                    historyCount = converted.history.size,
                    readChaptersCount = converted.readChapters.size,
                    hasSettings = false,
                    hasStatistics = false,
                    sourceApp = "LNReader"
                ))
            }

            val backupJson = readFromUri(uri)
                ?: return@withContext Result.failure(Exception("Could not read backup file"))

            // Check if it's a QuickNovel backup
            if (quickNovelConverter.isQuickNovelBackup(backupJson)) {
                val converted = quickNovelConverter.convert(backupJson)
                return@withContext Result.success(BackupMetadata(
                    version = converted.version,
                    createdAt = converted.createdAt,
                    appVersion = "QuickNovel Import",
                    deviceInfo = converted.deviceInfo,
                    libraryCount = converted.library.size,
                    bookmarkCount = converted.bookmarks.size,
                    historyCount = converted.history.size,
                    readChaptersCount = converted.readChapters.size,
                    hasSettings = converted.appSettings != null,
                    hasStatistics = false,
                    sourceApp = "QuickNovel"
                ))
            }

            // Regular Kothagolp backup
            val backup = json.decodeFromString<BackupData>(backupJson)

            Result.success(BackupMetadata(
                version = backup.version,
                createdAt = backup.createdAt,
                appVersion = backup.appVersion,
                deviceInfo = backup.deviceInfo,
                libraryCount = backup.library.size,
                bookmarkCount = backup.bookmarks.size,
                historyCount = backup.history.size,
                readChaptersCount = backup.readChapters.size,
                hasSettings = backup.appSettings != null,
                hasStatistics = backup.readingStats.isNotEmpty() || backup.readingStreak != null,
                sourceApp = "Kothagolp"
            ))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Restore backup from URI with options
     * Supports both Kothagolp and QuickNovel formats
     */
    suspend fun restoreFromUri(
        uri: Uri,
        options: RestoreOptions = RestoreOptions()
    ): RestoreResult = withContext(Dispatchers.IO) {
        try {
            // LNReader backups are a zip, not text — handled before any text read.
            if (lnReaderConverter.isLNReaderBackup(context, uri)) {
                val backup = try {
                    lnReaderConverter.convert(context, uri)
                } catch (e: Exception) {
                    return@withContext RestoreResult(
                        success = false,
                        error = "Invalid LNReader backup: ${e.message}"
                    )
                }
                return@withContext restoreBackupData(backup, options)
            }

            val backupJson = readFromUri(uri)
                ?: return@withContext RestoreResult(
                    success = false,
                    error = "Could not read backup file"
                )

            val backup = try {
                // Check if it's a QuickNovel backup and convert it
                if (quickNovelConverter.isQuickNovelBackup(backupJson)) {
                    quickNovelConverter.convert(backupJson)
                } else {
                    json.decodeFromString<BackupData>(backupJson)
                }
            } catch (e: Exception) {
                return@withContext RestoreResult(
                    success = false,
                    error = "Invalid backup format: ${e.message}"
                )
            }

            // Validate version (only for native Kothagolp backups)
            if (backup.appVersion != "QuickNovel Import" &&
                backup.appVersion != "LNReader Import" &&
                backup.version > BackupData.CURRENT_VERSION) {
                return@withContext RestoreResult(
                    success = false,
                    error = "Backup version ${backup.version} is newer than supported version ${BackupData.CURRENT_VERSION}"
                )
            }

            restoreBackupData(backup, options)
        } catch (e: Exception) {
            RestoreResult(
                success = false,
                error = e.message ?: "Unknown error during restore"
            )
        }
    }

    /**
     * Restore backup from JSON string
     */
    suspend fun restoreFromJson(
        backupJson: String,
        options: RestoreOptions = RestoreOptions()
    ): RestoreResult = withContext(Dispatchers.IO) {
        try {
            val backup = if (quickNovelConverter.isQuickNovelBackup(backupJson)) {
                quickNovelConverter.convert(backupJson)
            } else {
                json.decodeFromString<BackupData>(backupJson)
            }
            restoreBackupData(backup, options)
        } catch (e: Exception) {
            RestoreResult(
                success = false,
                error = e.message ?: "Unknown error parsing backup"
            )
        }
    }

    suspend fun restoreBackupData(
        backup: BackupData,
        options: RestoreOptions
    ): RestoreResult {
        val libraryDao = database.libraryDao()
        val bookmarkDao = database.bookmarkDao()
        val historyDao = database.historyDao()
        val statsDao = database.statsDao()

        var libraryCount = 0
        var bookmarkCount = 0
        var historyCount = 0
        var readChaptersCount = 0
        var statsCount = 0
        var settingsRestored = false

        return try {
            // One transaction instead of one auto-commit per row — a restore of
            // a year of stats across dozens of novels used to be thousands of
            // separate fsync'd commits; this makes it one.
            database.withTransaction {
            // Clear existing data if not merging
            if (!options.mergeWithExisting) {
                if (options.restoreLibrary) libraryDao.deleteAll()
                if (options.restoreBookmarks) bookmarkDao.deleteAll()
                if (options.restoreHistory) {
                    historyDao.deleteAll()
                    historyDao.clearAllReadChapters()
                }
                if (options.restoreStatistics) {
                    statsDao.deleteAllStats()
                    statsDao.deleteStreak()
                }
            }

            // Restore library
            if (options.restoreLibrary) {
                backup.library.forEach { item ->
                    val entity = item.toEntity()
                    if (options.mergeWithExisting) {
                        // Include tombstoned rows: a local deletion must take part
                        // in the merge, otherwise the remote copy looks "new" and
                        // silently resurrects the book.
                        val existing = libraryDao.getByUrlIncludingDeleted(entity.url)
                        val resolved = existing?.mergeForSync(entity) ?: entity
                        libraryDao.insert(resolved)
                        // Record the agreement: this row now matches what the
                        // payload carries, so future syncs can tell a real local
                        // edit from a row that simply already agreed. Without
                        // advancing the baseline every row looks permanently
                        // "changed locally" and 3-way merge degrades to guessing.
                        libraryDao.markSynced(resolved.url, resolved.version)
                        libraryCount++
                    } else {
                        libraryDao.insert(entity)
                        libraryDao.markSynced(entity.url, entity.version)
                        libraryCount++
                    }
                }

                // Bridge synced scroll positions into scrollPrefs so the reader
                // resumes at the exact segment on Device B. Only overwrite if the
                // synced position is newer — Device B ahead means keep local.
                //
                // The merged row that lands in the DB is what we bridge from, not
                // the raw remote item: the remote may have lost the merge. And a
                // position is only written when its chapter index actually points
                // at the chapter it was recorded in — pairing one chapter's URL
                // with another chapter's index is what used to yank the reader
                // back to an old chapter no matter which one was opened.
                backup.library.forEach { item ->
                    val merged = libraryDao.getByUrlIncludingDeleted(item.url) ?: return@forEach
                    if (merged.deletedAt != null) return@forEach
                    val chapterUrl = merged.lastChapterUrl ?: return@forEach
                    val lastReadAt = merged.lastReadAt ?: return@forEach
                    if (merged.lastReadChapterIndex < 0) return@forEach
                    val local = preferencesManager.getReadingPosition(chapterUrl)
                    if (local == null || lastReadAt > local.timestamp) {
                        preferencesManager.saveReadingPosition(
                            chapterUrl = chapterUrl,
                            segmentId = "seg-${merged.lastScrollIndex}",
                            segmentIndex = merged.lastScrollIndex,
                            progress = 0f,
                            offset = merged.lastScrollOffset,
                            chapterIndex = merged.lastReadChapterIndex
                        )
                    }
                }
            }

            // Restore bookmarks
            if (options.restoreBookmarks) {
                val existingBookmarks = if (options.mergeWithExisting) {
                    bookmarkDao.getAll().map { it.syncKey() }.toMutableSet()
                } else {
                    mutableSetOf()
                }

                backup.bookmarks.forEach { item ->
                    val entity = item.toEntity()
                    if (!options.mergeWithExisting || existingBookmarks.add(entity.syncKey())) {
                        bookmarkDao.insert(entity)
                        bookmarkCount++
                    }
                }
            }

            // Restore history
            if (options.restoreHistory) {
                backup.history.forEach { item ->
                    val existing = historyDao.getByNovelUrl(item.novelUrl)
                    if (existing == null || item.timestamp > existing.timestamp) {
                        historyDao.insert(item.toEntity())
                        historyCount++
                    }
                }

                // Restore read chapters
                backup.readChapters.forEach { item ->
                    historyDao.markChapterRead(item.toEntity())
                    readChaptersCount++
                }
            }

            // Restore statistics
            if (options.restoreStatistics) {
                backup.readingStats.forEach { item ->
                    val entity = item.toEntity()
                    val existing = if (options.mergeWithExisting) {
                        statsDao.getStatsForNovelDay(entity.novelUrl, entity.date)
                    } else {
                        null
                    }
                    statsDao.insertStats(existing?.mergeForSync(entity) ?: entity)
                    statsCount++
                }
                backup.readingStreak?.let { streak ->
                    val existing = statsDao.getStreak()
                    if (existing == null) {
                        statsDao.updateStreak(streak.toEntity())
                    } else {
                        // Merge: take best of both devices for every counter
                        val merged = streak.toEntity().copy(
                            currentStreak = maxOf(streak.currentStreak, existing.currentStreak),
                            longestStreak = maxOf(streak.longestStreak, existing.longestStreak),
                            lastReadDate = maxOf(streak.lastReadDate, existing.lastReadDate),
                            totalDaysRead = maxOf(streak.totalDaysRead, existing.totalDaysRead),
                            totalReadingTimeSeconds = maxOf(
                                streak.totalReadingTimeSeconds,
                                existing.totalReadingTimeSeconds
                            ),
                            updatedAt = maxOf(streak.updatedAt, existing.updatedAt)
                        )
                        statsDao.updateStreak(merged)
                    }
                }
            }
            } // end database.withTransaction

            // Restore settings
            if (options.restoreSettings) {
                // Keep the authoring time from the payload. Stamping "now" here
                // would inflate this device's clock over every other device and
                // let these just-received values overwrite genuinely newer edits
                // made elsewhere on the next sync.
                backup.appSettings?.let { settings ->
                    preferencesManager.updateAppSettings(
                        settings = settings.toAppSettings(),
                        updatedAt = settings.updatedAt
                    )
                }
                backup.readerSettings?.let { settings ->
                    preferencesManager.updateReaderSettings(
                        settings = settings.toReaderSettings(),
                        updatedAt = settings.updatedAt
                    )
                }
                backup.textReplacements.forEach(preferencesManager::restoreTextReplacements)
                settingsRestored = true
            }

            RestoreResult(
                success = true,
                libraryRestored = libraryCount,
                bookmarksRestored = bookmarkCount,
                historyRestored = historyCount,
                readChaptersRestored = readChaptersCount,
                statsRestored = statsCount,
                settingsRestored = settingsRestored
            )
        } catch (e: Exception) {
            RestoreResult(
                success = false,
                error = e.message ?: "Error during restore",
                libraryRestored = libraryCount,
                bookmarksRestored = bookmarkCount,
                historyRestored = historyCount,
                readChaptersRestored = readChaptersCount,
                statsRestored = statsCount
            )
        }
    }

    // ================================================================
    // HELPERS
    // ================================================================

    private fun readFromUri(uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).readText()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun getAppVersion(): String {
        return try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }
            "${packageInfo.versionName} ($versionCode)"
        } catch (e: Exception) {
            "unknown"
        }
    }

    private fun getDeviceInfo(): String {
        return "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"
    }
}

// ================================================================
// EXTENSION FUNCTIONS - Entity to Backup
// ================================================================

private fun LibraryEntity.toBackup() = LibraryBackup(
    url = url,
    name = name,
    posterUrl = posterUrl,
    apiName = apiName,
    latestChapter = latestChapter,
    addedAt = addedAt,
    readingStatus = readingStatus,
    lastChapterUrl = lastChapterUrl,
    lastChapterName = lastChapterName,
    lastReadAt = lastReadAt,
    lastScrollIndex = lastScrollIndex,
    lastScrollOffset = lastScrollOffset,
    totalChapterCount = totalChapterCount,
    acknowledgedChapterCount = acknowledgedChapterCount,
    lastCheckedAt = lastCheckedAt,
    lastUpdatedAt = lastUpdatedAt,
    lastReadChapterIndex = lastReadChapterIndex,
    unreadChapterCount = unreadChapterCount
,
    deletedAt = deletedAt,
    version = version
)

private fun BookmarkEntity.toBackup() = BookmarkBackup(
    novelUrl = novelUrl,
    novelName = novelName,
    chapterUrl = chapterUrl,
    chapterName = chapterName,
    segmentId = segmentId,
    segmentIndex = segmentIndex,
    textSnippet = textSnippet,
    note = note,
    category = category,
    color = color,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun HistoryEntity.toBackup() = HistoryBackup(
    novelUrl = novelUrl,
    novelName = novelName,
    posterUrl = posterUrl,
    chapterName = chapterName,
    chapterUrl = chapterUrl,
    apiName = apiName,
    timestamp = timestamp
)

private fun ReadChapterEntity.toBackup() = ReadChapterBackup(
    chapterUrl = chapterUrl,
    novelUrl = novelUrl,
    readAt = readAt,
    unreadAt = unreadAt
)

private fun ReadingStatsEntity.toBackup() = ReadingStatsBackup(
    novelUrl = novelUrl,
    novelName = novelName,
    date = date,
    readingTimeSeconds = readingTimeSeconds,
    chaptersRead = chaptersRead,
    wordsRead = wordsRead,
    sessionsCount = sessionsCount,
    longestSessionSeconds = longestSessionSeconds,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun ReadingStreakEntity.toBackup() = ReadingStreakBackup(
    currentStreak = currentStreak,
    longestStreak = longestStreak,
    lastReadDate = lastReadDate,
    totalDaysRead = totalDaysRead,
    totalReadingTimeSeconds = totalReadingTimeSeconds,
    updatedAt = updatedAt
)

private fun AppSettings.toBackup(updatedAt: Long) = AppSettingsBackup(
    updatedAt = updatedAt,
    themeMode = themeMode.name,
    amoledBlack = amoledBlack,
    useDynamicColor = useDynamicColor,
    uiDensity = uiDensity.name,
    libraryGridColumns = GridColumns.toInt(libraryGridColumns),
    browseGridColumns = GridColumns.toInt(browseGridColumns),
    searchGridColumns = GridColumns.toInt(searchGridColumns),
    showBadges = showBadges,
    libraryDisplayMode = libraryDisplayMode.name,
    browseDisplayMode = browseDisplayMode.name,
    searchDisplayMode = searchDisplayMode.name,
    ratingFormat = ratingFormat.name,
    defaultLibrarySort = defaultLibrarySort.name,
    defaultLibraryFilter = LibraryFilter.sanitizeDefault(
        defaultLibraryFilter,
        enabledLibraryFilters
    ).name,
    hideSpicyLibraryContent = hideSpicyLibraryContent,
    enabledLibraryFilters = LibraryFilter.shelfOptions()
        .filter { it in enabledLibraryFilters }
        .map { it.name },
    libraryShelfOrder = libraryShelfOrder.map { it.name },
    autoDownloadEnabled = autoDownloadEnabled,
    autoDownloadOnWifiOnly = autoDownloadOnWifiOnly,
    autoDownloadLimit = autoDownloadLimit,
    autoDownloadForStatuses = autoDownloadForStatuses.map { it.name },
    searchResultsPerProvider = searchResultsPerProvider,
    keepScreenOn = keepScreenOn,
    infiniteScroll = infiniteScroll,
    providerOrder = providerOrder,
    disabledProviders = disabledProviders.toList()
)

private fun ReaderSettings.toBackup(updatedAt: Long) = ReaderSettingsBackup(
    updatedAt = updatedAt,
    fontSize = fontSize,
    lineHeight = lineHeight,
    fontFamily = fontFamily.id,
    fontWeight = fontWeight.value,
    textAlign = textAlign.id,
    theme = theme.id,
    marginHorizontal = marginHorizontal,
    marginVertical = marginVertical,
    paragraphSpacing = paragraphSpacing,
    paragraphIndent = paragraphIndent,
    letterSpacing = letterSpacing,
    wordSpacing = wordSpacing,
    maxWidth = maxWidth.id,
    hyphenation = hyphenation,
    keepScreenOn = keepScreenOn,
    showProgress = showProgress,
    progressStyle = progressStyle.id,
    showReadingTime = showReadingTime,
    showChapterTitle = showChapterTitle,
    volumeKeyNavigation = volumeKeyNavigation,
    volumeKeyDirection = volumeKeyDirection.id,
    readingDirection = readingDirection.id,
    scrollMode = scrollMode.id,
    pageAnimation = pageAnimation.id,
    smoothScroll = smoothScroll,
    scrollSensitivity = scrollSensitivity,
    edgeGestures = edgeGestures,
    longPressSelection = longPressSelection,
    autoHideControlsDelay = autoHideControlsDelay,
    brightness = brightness,
    warmthFilter = warmthFilter,
    autoScrollEnabled = autoScrollEnabled,
    autoScrollSpeed = autoScrollSpeed,
    forceHighContrast = forceHighContrast,
    reduceMotion = reduceMotion,
    largerTouchTargets = largerTouchTargets,
    // Tap zones
    tapHorizontalZoneRatio = tapZones.horizontalZoneRatio,
    tapVerticalZoneRatio = tapZones.verticalZoneRatio,
    tapLeftAction = tapZones.leftZoneAction.id,
    tapRightAction = tapZones.rightZoneAction.id,
    tapTopAction = tapZones.topZoneAction.id,
    tapBottomAction = tapZones.bottomZoneAction.id,
    tapCenterAction = tapZones.centerZoneAction.id,
    tapDoubleTapAction = tapZones.doubleTapAction.id
)

// ================================================================
// EXTENSION FUNCTIONS - Backup to Entity
// ================================================================

private fun LibraryBackup.toEntity() = LibraryEntity(
    url = url,
    name = name,
    posterUrl = posterUrl,
    apiName = apiName,
    latestChapter = latestChapter,
    addedAt = addedAt,
    readingStatus = readingStatus,
    lastChapterUrl = lastChapterUrl,
    lastChapterName = lastChapterName,
    lastReadAt = lastReadAt,
    lastScrollIndex = lastScrollIndex,
    lastScrollOffset = lastScrollOffset,
    totalChapterCount = totalChapterCount,
    acknowledgedChapterCount = acknowledgedChapterCount,
    lastCheckedAt = lastCheckedAt,
    lastUpdatedAt = lastUpdatedAt,
    lastReadChapterIndex = lastReadChapterIndex,
    unreadChapterCount = unreadChapterCount
,
    deletedAt = deletedAt,
    version = version
)

/**
 * Test hook for [mergeForSync], which is private to this file. The 3-way merge
 * is the heart of sync correctness, so it is exercised directly rather than
 * only through a full restore.
 */
@androidx.annotation.VisibleForTesting
internal fun LibraryEntity.mergeForSyncForTest(remote: LibraryEntity): LibraryEntity =
    mergeForSync(remote)

/**
 * Merges a remote library entry into the local one.
 *
 * This is a 3-way merge. `syncedVersion` is the baseline: the version this row
 * had when it last agreed with Drive. Comparing against it separates "changed
 * here since we last agreed" from "identical to what we already had" — without
 * a baseline every difference looks like a conflict and has to be guessed at,
 * which is how one device's real edits kept losing to another's stale copy.
 *
 *  - only this device changed  -> keep local, no conflict
 *  - only the other changed    -> take remote, no conflict
 *  - both changed              -> a real conflict; resolve field-wise below
 *
 * Field-wise rules for a real conflict:
 *  - The reading position is atomic and resolved by *recency*, never by version.
 *    The counter counts edits, not progress: a device that opened a book twenty
 *    times is not the device that read furthest, and picking it would undo real
 *    progress.
 *  - Deletion competes with the other side's activity on recency.
 *  - Counters that only grow take the max.
 */
private fun LibraryEntity.mergeForSync(remote: LibraryEntity): LibraryEntity {
    val localChanged = version > syncedVersion
    val remoteChanged = remote.version > syncedVersion

    return when {
        // Nothing changed anywhere since the last agreement, or only this device
        // moved: local already represents the newest intent.
        localChanged && !remoteChanged -> this
        // Only the other device moved: adopt it wholesale, but keep our own
        // sync bookkeeping (syncedVersion is per-device, never synced).
        !localChanged && remoteChanged -> remote.copy(syncedVersion = syncedVersion)
        // Neither side reports a change. Fall back to the timestamp rules so
        // rows written before versioning existed (version == 0 everywhere) still
        // reconcile instead of silently freezing.
        !localChanged && !remoteChanged -> resolveByRecency(remote)
        // Both changed: a genuine conflict.
        else -> resolveByRecency(remote)
    }
}

/**
 * Timestamp-based resolution, used when both devices changed a row (or when no
 * version information is available yet).
 */
private fun LibraryEntity.resolveByRecency(remote: LibraryEntity): LibraryEntity {
    val localReadAt = lastReadAt ?: 0L
    val remoteReadAt = remote.lastReadAt ?: 0L

    // Whole-entity winner for the reading position (ties keep local).
    val newestRead = if (remoteReadAt > localReadAt) remote else this
    val newestMetadata = if (remote.lastUpdatedAt > lastUpdatedAt) remote else this

    // Deletion vs. presence: the higher change counter is the more recent
    // authoritative edit and its state wins (a re-add bumps version past the
    // tombstone). Only ties fall back to activity recency.
    val localDeletedAt = deletedAt
    val remoteDeletedAt = remote.deletedAt
    val mergedDeletedAt = when {
        localDeletedAt == null && remoteDeletedAt == null -> null
        version > remote.version -> localDeletedAt
        remote.version > version -> remoteDeletedAt
        localDeletedAt != null && remoteDeletedAt != null ->
            maxOf(localDeletedAt, remoteDeletedAt)
        else -> {
            val deletion = localDeletedAt ?: remoteDeletedAt!!
            val otherSide = if (localDeletedAt != null) remote else this
            val otherActivity = maxOf(otherSide.lastReadAt ?: 0L, otherSide.lastUpdatedAt)
            if (otherActivity > deletion) null else deletion
        }
    }

    return newestMetadata.copy(
        name = newestMetadata.name.ifBlank { newestRead.name },
        posterUrl = newestMetadata.posterUrl ?: newestRead.posterUrl,
        latestChapter = newestMetadata.latestChapter ?: newestRead.latestChapter,
        addedAt = minOf(addedAt, remote.addedAt),
        readingStatus = newestMetadata.readingStatus,
        // --- atomic reading position: all from newestRead ---
        lastChapterUrl = newestRead.lastChapterUrl,
        lastChapterName = newestRead.lastChapterName,
        lastReadAt = newestRead.lastReadAt,
        lastScrollIndex = newestRead.lastScrollIndex,
        lastScrollOffset = newestRead.lastScrollOffset,
        lastReadChapterIndex = newestRead.lastReadChapterIndex,
        unreadChapterCount = newestRead.unreadChapterCount.coerceAtLeast(0),
        // --- monotonic counters ---
        totalChapterCount = maxOf(totalChapterCount, remote.totalChapterCount),
        acknowledgedChapterCount = maxOf(acknowledgedChapterCount, remote.acknowledgedChapterCount),
        lastCheckedAt = maxOf(lastCheckedAt, remote.lastCheckedAt),
        lastUpdatedAt = maxOf(lastUpdatedAt, remote.lastUpdatedAt),
        deletedAt = mergedDeletedAt,
        // Conflict resolved: the surviving row supersedes both sides.
        version = maxOf(version, remote.version),
        syncedVersion = syncedVersion
    )
}

private fun BookmarkBackup.toEntity() = BookmarkEntity(
    novelUrl = novelUrl,
    novelName = novelName,
    chapterUrl = chapterUrl,
    chapterName = chapterName,
    segmentId = segmentId,
    segmentIndex = segmentIndex,
    textSnippet = textSnippet,
    note = note,
    category = category,
    color = color,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun BookmarkEntity.syncKey(): String {
    return buildString {
        append(novelUrl)
        append('|')
        append(chapterUrl)
        append('|')
        append(segmentId ?: textSnippet.orEmpty())
        append('|')
        append(segmentIndex)
        append('|')
        append(category)
    }
}

private fun HistoryBackup.toEntity() = HistoryEntity(
    novelUrl = novelUrl,
    novelName = novelName,
    posterUrl = posterUrl,
    chapterName = chapterName,
    chapterUrl = chapterUrl,
    apiName = apiName,
    timestamp = timestamp
)

private fun ReadChapterBackup.toEntity() = ReadChapterEntity(
    chapterUrl = chapterUrl,
    novelUrl = novelUrl,
    readAt = readAt,
    unreadAt = unreadAt
)

private fun ReadingStatsBackup.toEntity() = ReadingStatsEntity(
    novelUrl = novelUrl,
    novelName = novelName,
    date = date,
    readingTimeSeconds = readingTimeSeconds,
    chaptersRead = chaptersRead,
    wordsRead = wordsRead,
    sessionsCount = sessionsCount,
    longestSessionSeconds = longestSessionSeconds,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun ReadingStatsEntity.mergeForSync(remote: ReadingStatsEntity): ReadingStatsEntity {
    return copy(
        novelName = if (remote.updatedAt >= updatedAt) remote.novelName else novelName,
        readingTimeSeconds = maxOf(readingTimeSeconds, remote.readingTimeSeconds),
        chaptersRead = maxOf(chaptersRead, remote.chaptersRead),
        wordsRead = maxOf(wordsRead, remote.wordsRead),
        sessionsCount = maxOf(sessionsCount, remote.sessionsCount),
        longestSessionSeconds = maxOf(longestSessionSeconds, remote.longestSessionSeconds),
        createdAt = minOf(createdAt, remote.createdAt),
        updatedAt = maxOf(updatedAt, remote.updatedAt)
    )
}

private fun ReadingStreakBackup.toEntity() = ReadingStreakEntity(
    currentStreak = currentStreak,
    longestStreak = longestStreak,
    lastReadDate = lastReadDate,
    totalDaysRead = totalDaysRead,
    totalReadingTimeSeconds = totalReadingTimeSeconds,
    updatedAt = updatedAt
)

private fun AppSettingsBackup.toAppSettings(): AppSettings {
    val restoredEnabledLibraryFilters = LibraryFilter.sanitizeEnabledShelves(
        enabledLibraryFilters.mapNotNull {
            try { LibraryFilter.valueOf(it) } catch (e: Exception) { null }
        }.toSet()
    )

    return AppSettings(
        themeMode = try { ThemeMode.valueOf(themeMode) } catch (e: Exception) { ThemeMode.DARK },
        amoledBlack = amoledBlack,
        useDynamicColor = useDynamicColor,
        uiDensity = try { UiDensity.valueOf(uiDensity) } catch (e: Exception) { UiDensity.DEFAULT },
        libraryGridColumns = GridColumns.fromInt(libraryGridColumns),
        browseGridColumns = GridColumns.fromInt(browseGridColumns),
        searchGridColumns = GridColumns.fromInt(searchGridColumns),
        showBadges = showBadges,
        libraryDisplayMode = try { DisplayMode.valueOf(libraryDisplayMode) } catch (e: Exception) { DisplayMode.GRID },
        browseDisplayMode = try { DisplayMode.valueOf(browseDisplayMode) } catch (e: Exception) { DisplayMode.GRID },
        searchDisplayMode = try { DisplayMode.valueOf(searchDisplayMode) } catch (e: Exception) { DisplayMode.GRID },
        ratingFormat = try { RatingFormat.valueOf(ratingFormat) } catch (e: Exception) { RatingFormat.TEN_POINT },
        defaultLibrarySort = try { LibrarySortOrder.valueOf(defaultLibrarySort) } catch (e: Exception) { LibrarySortOrder.LAST_READ },
        enabledLibraryFilters = restoredEnabledLibraryFilters,
        defaultLibraryFilter = try {
            LibraryFilter.sanitizeDefault(
                LibraryFilter.valueOf(defaultLibraryFilter),
                restoredEnabledLibraryFilters
            )
        } catch (e: Exception) {
            LibraryFilter.sanitizeDefault(
                LibraryFilter.DOWNLOADED,
                restoredEnabledLibraryFilters
            )
        },
        hideSpicyLibraryContent = hideSpicyLibraryContent,
        libraryShelfOrder = libraryShelfOrder.mapNotNull {
            try { LibraryFilter.valueOf(it) } catch (e: Exception) { null }
        },
        autoDownloadEnabled = autoDownloadEnabled,
        autoDownloadOnWifiOnly = autoDownloadOnWifiOnly,
        autoDownloadLimit = autoDownloadLimit,
        autoDownloadForStatuses = autoDownloadForStatuses.mapNotNull {
            try { ReadingStatus.valueOf(it) } catch (e: Exception) { null }
        }.toSet(),
        searchResultsPerProvider = searchResultsPerProvider,
        keepScreenOn = keepScreenOn,
        infiniteScroll = infiniteScroll,
        providerOrder = providerOrder,
        disabledProviders = disabledProviders.toSet()
    )
}

private fun ReaderSettingsBackup.toReaderSettings(): ReaderSettings {
    val fontFamily = FontFamily.fromId(fontFamily) ?: FontFamily.SYSTEM_SERIF
    val fontWeight = FontWeight.fromValue(fontWeight)
    val textAlign = TextAlign.fromId(textAlign)
    val theme = ReaderTheme.fromId(theme)
    val maxWidthEnum = MaxWidth.fromId(maxWidth)
    val progressStyleEnum = ProgressStyle.fromId(progressStyle)
    val volumeKeyDir = VolumeKeyDirection.fromId(volumeKeyDirection)
    val readingDir = ReadingDirection.fromId(readingDirection)
    val scrollModeEnum = ScrollMode.fromId(scrollMode)
    val pageAnimationEnum = PageAnimation.fromId(pageAnimation)

    val tapZoneConfig = TapZoneConfig(
        horizontalZoneRatio = tapHorizontalZoneRatio,
        verticalZoneRatio = tapVerticalZoneRatio,
        leftZoneAction = TapAction.fromId(tapLeftAction),
        rightZoneAction = TapAction.fromId(tapRightAction),
        topZoneAction = TapAction.fromId(tapTopAction),
        bottomZoneAction = TapAction.fromId(tapBottomAction),
        centerZoneAction = TapAction.fromId(tapCenterAction),
        doubleTapAction = TapAction.fromId(tapDoubleTapAction)
    )

    return ReaderSettings(
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontFamily = fontFamily,
        fontWeight = fontWeight,
        textAlign = textAlign,
        theme = theme,
        marginHorizontal = marginHorizontal,
        marginVertical = marginVertical,
        paragraphSpacing = paragraphSpacing,
        paragraphIndent = paragraphIndent,
        letterSpacing = letterSpacing,
        wordSpacing = wordSpacing,
        maxWidth = maxWidthEnum,
        hyphenation = hyphenation,
        keepScreenOn = keepScreenOn,
        showProgress = showProgress,
        progressStyle = progressStyleEnum,
        showReadingTime = showReadingTime,
        showChapterTitle = showChapterTitle,
        volumeKeyNavigation = volumeKeyNavigation,
        volumeKeyDirection = volumeKeyDir,
        readingDirection = readingDir,
        scrollMode = scrollModeEnum,
        pageAnimation = pageAnimationEnum,
        smoothScroll = smoothScroll,
        scrollSensitivity = scrollSensitivity,
        edgeGestures = edgeGestures,
        longPressSelection = longPressSelection,
        autoHideControlsDelay = autoHideControlsDelay,
        brightness = brightness,
        warmthFilter = warmthFilter,
        autoScrollEnabled = autoScrollEnabled,
        autoScrollSpeed = autoScrollSpeed,
        forceHighContrast = forceHighContrast,
        reduceMotion = reduceMotion,
        largerTouchTargets = largerTouchTargets,
        tapZones = tapZoneConfig
    )
}
