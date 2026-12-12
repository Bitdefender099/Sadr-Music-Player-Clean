package chromahub.rhythm.app.core.domain.scan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryScanCachePolicyTest {
    @Test
    fun detectsAnIncompleteOldCacheAgainstTheLastMediaStoreCount() {
        assertTrue(LibraryScanCachePolicy.needsFullRefresh(100, -1, 612))
    }

    @Test
    fun detectsCacheTruncationAgainstThePersistedScannedLibraryCount() {
        assertTrue(LibraryScanCachePolicy.needsFullRefresh(100, 612, 612))
    }

    @Test
    fun acceptsACompleteLibraryCache() {
        assertFalse(LibraryScanCachePolicy.needsFullRefresh(612, 612, 612))
    }

    @Test
    fun trustsThePersistedLibraryCountWhenFiltersReducedTheMediaStoreCandidates() {
        assertFalse(LibraryScanCachePolicy.needsFullRefresh(100, 100, 612))
    }

    @Test
    fun doesNotInferMissingRowsWithoutAnyHistoricalCount() {
        assertFalse(LibraryScanCachePolicy.needsFullRefresh(100, -1, -1))
    }

    @Test
    fun rejectsAnInvalidCachedCount() {
        assertTrue(LibraryScanCachePolicy.needsFullRefresh(-1, 100, 612))
    }
}
