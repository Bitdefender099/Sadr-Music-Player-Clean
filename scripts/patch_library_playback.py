#!/usr/bin/env python3
"""Patch the pinned Rhythm sources for complete-library scans and non-repeating shuffle."""
from pathlib import Path
ROOT = Path(".")

def replace_once(path: Path, old: str, new: str, label: str) -> None:
    data = path.read_text()
    count = data.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected exactly one anchor in {path}, found {count}")
    path.write_text(data.replace(old, new, 1))

scan = ROOT / "app/src/main/java/chromahub/rhythm/app/core/domain/scan/MediaScanEngine.kt"
replace_once(scan,
"""            var processed = 0
            var lastProgressEmitTime = 0L

                while (cursor.moveToNext()) {
                    processed++
                    val id = cursor.getLong(colId).toString()
""",
"""            var processed = 0
            var lastProgressEmitTime = 0L
            var skippedRows = 0

                while (cursor.moveToNext()) {
                    processed++
                    try {
                    val id = cursor.getLong(colId).toString()
""", "Per-row scan guard start")
replace_once(scan,
"""                    if (nowTime - lastProgressEmitTime >= 150 || processed == totalCount) {
                        _scanProgress.value = ScanProgress(processed, totalCount, ScanPhase.Songs, 0)
                        lastProgressEmitTime = nowTime
                        yield()
                    }
                }
            }
""",
"""                    if (nowTime - lastProgressEmitTime >= 150 || processed == totalCount) {
                        _scanProgress.value = ScanProgress(processed, totalCount, ScanPhase.Songs, 0)
                        lastProgressEmitTime = nowTime
                        yield()
                    }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        skippedRows++
                        Log.w(TAG, "Skipping unreadable MediaStore row $processed/$totalCount (${e.javaClass.simpleName})", e)
                    }
                }
                if (skippedRows > 0) {
                    Log.w(TAG, "MediaStore scan skipped $skippedRows malformed rows; continued scanning remaining tracks")
                }
            }
""", "Per-row scan guard end")
replace_once(scan,
"""                context.getSharedPreferences("library_scan_metadata", Context.MODE_PRIVATE)
                    .edit { putInt("last_scan_mediastore_count", rawMediaStoreCount) }
                Log.d(TAG, "Saved MediaStore count ($rawMediaStoreCount) to library_scan_metadata")
""",
"""                context.getSharedPreferences("library_scan_metadata", Context.MODE_PRIVATE)
                    .edit {
                        putInt("last_scan_mediastore_count", rawMediaStoreCount)
                        putInt("last_scan_library_count", scannedSongs.size)
                    }
                Log.d(TAG, "Saved MediaStore candidate count ($rawMediaStoreCount) and complete library count (${scannedSongs.size})")
""", "Persist complete library count")
repository = ROOT / "app/src/main/java/chromahub/rhythm/app/features/local/data/repository/MusicRepositoryImpl.kt"
replace_once(repository,
"""            val lastScanCount = libraryScanPrefs.getInt("last_scan_mediastore_count", -1)
            if (lastScanCount == -1) {
""",
"""            val lastScanCount = libraryScanPrefs.getInt("last_scan_mediastore_count", -1)
            val lastScanLibraryCount = libraryScanPrefs.getInt("last_scan_library_count", -1)
            if (chromahub.rhythm.app.core.domain.scan.LibraryScanCachePolicy.needsFullRefresh(
                    cachedCount = cachedCount,
                    lastScannedLibraryCount = lastScanLibraryCount,
                    lastScannedMediaStoreCount = lastScanCount.takeIf { it >= 0 } ?: mediaStoreCount
                )
            ) {
                Log.w(
                    TAG,
                    "Staleness check: cached library is incomplete (cached=$cachedCount, lastScannedLibrary=$lastScanLibraryCount, lastMediaStore=$lastScanCount); requesting full rescan"
                )
                return true
            }
            if (lastScanCount == -1) {
""", "Incomplete Room cache detection")

viewmodel = ROOT / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/viewmodel/MusicViewModel.kt"
helper_anchor = """    fun playQueue(songs: List<Song>, enableShuffle: Boolean? = null, startIndex: Int = 0, pinStartIndex: Boolean = false) {
"""
helper = """    private fun enforceNoRepeatWhileShuffling(controller: MediaController) {
        if (controller.repeatMode != Player.REPEAT_MODE_OFF) {
            Log.i(TAG, "Shuffle enabled: disabling repeat so tracks cannot restart before the queue is exhausted")
            controller.repeatMode = Player.REPEAT_MODE_OFF
        }
        _repeatMode.value = Player.REPEAT_MODE_OFF
        if (appSettings.repeatModePersistence.value) {
            appSettings.setSavedRepeatMode(Player.REPEAT_MODE_OFF)
        }
    }

    fun playQueue(songs: List<Song>, enableShuffle: Boolean? = null, startIndex: Int = 0, pinStartIndex: Boolean = false) {
"""
replace_once(viewmodel, helper_anchor, helper, "Shuffle repeat policy helper")

viewmodel_data = viewmodel.read_text()
queue_start = viewmodel_data.index("    fun playQueue(songs: List<Song>")
queue_end = viewmodel_data.index("\n    // Store pending queue to play when controller becomes available", queue_start)
queue_block = viewmodel_data[queue_start:queue_end]
old_empty = """        if (songs.isEmpty()) {
            Log.e(TAG, "Cannot play empty queue")
            return
        }
        
        // Validate startIndex
        val validStartIndex = startIndex.coerceIn(0, songs.size - 1)
"""
new_empty = """        val queueInput = if (enableShuffle == true) songs.distinctBy { it.id } else songs
        if (queueInput.size != songs.size) {
            Log.w(TAG, "Shuffle queue removed ${songs.size - queueInput.size} duplicate song IDs")
        }
        if (queueInput.isEmpty()) {
            Log.e(TAG, "Cannot play empty queue")
            return
        }

        // Preserve the requested starting track after duplicate IDs are removed.
        val requestedStartId = songs.getOrNull(startIndex)?.id
        val validStartIndex = if (enableShuffle == true && requestedStartId != null) {
            queueInput.indexOfFirst { it.id == requestedStartId }.coerceAtLeast(0)
        } else {
            startIndex.coerceIn(0, queueInput.size - 1)
        }
"""
if queue_block.count(old_empty) != 1:
    raise SystemExit("Shuffle queue input anchor mismatch")
queue_block = queue_block.replace(old_empty, new_empty, 1)
queue_block = queue_block.replace("QueueBoard.buildShuffledQueue(songs, validStartIndex, shouldPinStart).songs", "QueueBoard.buildShuffledQueue(queueInput, validStartIndex, shouldPinStart).songs", 1)
queue_block = queue_block.replace("""                } else {
                    songs
                }
""", """                } else {
                    queueInput
                }
""", 1)
queue_block = queue_block.replace("                        controller.clearMediaItems()\n", "                        controller.clearMediaItems()\n                        if (enableShuffle == true) enforceNoRepeatWhileShuffling(controller)\n", 1)
queue_block = queue_block.replace("queueStateHolder.saveOriginalQueueState(songs, queueStateHolder.currentQueueSourceName.value)", "queueStateHolder.saveOriginalQueueState(queueInput, queueStateHolder.currentQueueSourceName.value)", 1)
if "QueueBoard.buildShuffledQueue(songs," in queue_block or "else {\n                    songs\n" in queue_block:
    raise SystemExit("A non-deduplicated shuffle queue path remains")
viewmodel_data = viewmodel.read_text()
viewmodel.write_text(viewmodel_data[:queue_start] + queue_block + viewmodel_data[queue_end:])

viewmodel_data = viewmodel.read_text()
repeat_anchor = """    fun toggleRepeatMode() {
        mediaController?.let { controller ->
            val currentMode = controller.repeatMode
"""
repeat_replacement = """    fun toggleRepeatMode() {
        mediaController?.let { controller ->
            if (_isShuffleEnabled.value) {
                enforceNoRepeatWhileShuffling(controller)
                Log.i(TAG, "Repeat remains off while shuffle is active")
                return@let
            }
            val currentMode = controller.repeatMode
"""
replace_once(viewmodel, repeat_anchor, repeat_replacement, "Prevent repeat while shuffle is active")

toggle_anchor = """            if (newShuffleMode) {
                // Enable Shuffle
"""
toggle_replacement = """            if (newShuffleMode) {
                // Shuffle always completes one pass through the queue before any track can repeat.
                enforceNoRepeatWhileShuffling(controller)
                // Enable Shuffle
"""
if viewmodel_data.count(toggle_anchor) != 1:
    raise SystemExit("toggleShuffle repeat-off anchor mismatch")
viewmodel.write_text(viewmodel_data.replace(toggle_anchor, toggle_replacement, 1))

player = ROOT / "app/src/main/java/chromahub/rhythm/app/shared/presentation/screens/player/ExpressivePlayerScreen.kt"
replace_once(player,
"""                            }) {
                                controlsCardContent()
                            }
                        }
                    }
                }

                val bottomButtonsContent = @Composable {
""",
"""                            }) {
                                controlsCardContent()
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RhythmControlButton(
                                    onClick = {
                                        HapticUtils.performHapticFeedback(context, haptic, HapticType.LIGHT)
                                        onToggleShuffle()
                                    },
                                    shape = playerControlShape,
                                    containerColor = if (isShuffleEnabled) primaryColor.copy(alpha = 0.22f) else skipButtonContainerColor,
                                    contentColor = if (isShuffleEnabled) primaryColor else skipButtonContentColor,
                                    size = 44.dp
                                ) {
                                    Icon(
                                        RhythmIcons.Player.Shuffle,
                                        stringResource(R.string.action_shuffle),
                                        Modifier.size(20.dp),
                                        tint = if (isShuffleEnabled) primaryColor else skipButtonContentColor
                                    )
                                }
                            }
                        }
                    }
                }

                val bottomButtonsContent = @Composable {
""", "Always-visible player shuffle button")


# The full-player shuffle control starts a shuffle across the entire local library,
# even when playback was originally started from a single track.
replace_once(
    viewmodel,
    """    fun playShuffledSongs() {
        val allSongs = _songs.value
        if (allSongs.isEmpty()) return
        playQueue(allSongs, enableShuffle = true)
    }
""",
    """    fun playShuffledSongs() {
        val allSongs = _songs.value
        if (allSongs.isEmpty()) return
        playQueue(allSongs, enableShuffle = true)
    }

    fun toggleShuffleAllLibrary() {
        if (_isShuffleEnabled.value) {
            toggleShuffle()
            return
        }
        val allSongs = _songs.value.distinctBy { it.id }
        if (allSongs.isEmpty()) {
            Log.w(TAG, "Cannot start library-wide shuffle: the music library is empty")
            return
        }
        Log.i(TAG, "Starting library-wide shuffle with ${allSongs.size} unique tracks")
        playQueue(allSongs, enableShuffle = true)
    }
""",
    "Library-wide player shuffle action"
)

playerScreen = ROOT / "app/src/main/java/chromahub/rhythm/app/shared/presentation/screens/player/PlayerScreen.kt"
replace_once(
    playerScreen,
    """    onToggleShuffle: () -> Unit = {},
    onToggleRepeat: () -> Unit = {},
""",
    """    onToggleShuffle: () -> Unit = {},
    onToggleShuffleAll: () -> Unit = onToggleShuffle,
    onToggleRepeat: () -> Unit = {},
""",
    "Player screen library shuffle callback"
)
replace_once(
    playerScreen,
    """            onToggleShuffle = onToggleShuffle,
            onToggleRepeat = onToggleRepeat,
            onToggleLyrics = { showLyricsView = !showLyricsView },
""",
    """            onToggleShuffle = onToggleShuffleAll,
            onToggleRepeat = onToggleRepeat,
            onToggleLyrics = { showLyricsView = !showLyricsView },
""",
    "Expressive player library shuffle callback"
)
replace_once(
    playerScreen,
    """            onToggleShuffle = onToggleShuffle,
            onToggleRepeat = onToggleRepeat,
            onToggleFavorite = onToggleFavorite,
""",
    """            onToggleShuffle = onToggleShuffleAll,
            onToggleRepeat = onToggleRepeat,
            onToggleFavorite = onToggleFavorite,
""",
    "Material player library shuffle callback"
)

navigation = ROOT / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/navigation/LocalNavigation.kt"
replace_once(
    navigation,
    """                        onToggleShuffle = onToggleShuffle,
                        onToggleRepeat = onToggleRepeat,
                        onAddToPlaylist = { showAddToPlaylistSheet.value = true },
""",
    """                        onToggleShuffle = onToggleShuffle,
                        onToggleShuffleAll = {
                            val currentIsStreaming = currentSong?.id?.let { it in streamingSongIds } == true
                            if (isStreamingMode || (unifiedLibraryEnabled && currentIsStreaming)) {
                                onToggleShuffle()
                            } else {
                                viewModel.toggleShuffleAllLibrary()
                            }
                        },
                        onToggleRepeat = onToggleRepeat,
                        onAddToPlaylist = { showAddToPlaylistSheet.value = true },
""",
    "Wire player shuffle button to full local library"
)

print("Nova complete-library scan recovery, row-level scan isolation, no-repeat shuffle, and fixed player shuffle control applied.")
