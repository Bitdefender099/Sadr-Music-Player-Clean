package chromahub.rhythm.app.core.domain.scan

/**
 * Detects a truncated Room library cache even when MediaStore's candidate count
 * has not changed since the previous scan.
 */
internal object LibraryScanCachePolicy {
    fun needsFullRefresh(
        cachedCount: Int,
        lastScannedLibraryCount: Int,
        lastScannedMediaStoreCount: Int
    ): Boolean {
        if (cachedCount < 0) return true
        if (lastScannedLibraryCount >= 0) {
            return cachedCount != lastScannedLibraryCount
        }
        // Compatibility with installations that predate the persisted library count.
        // This fallback may trigger one harmless extra scan when library filters are active.
        return lastScannedMediaStoreCount >= 0 && cachedCount < lastScannedMediaStoreCount
    }
}
