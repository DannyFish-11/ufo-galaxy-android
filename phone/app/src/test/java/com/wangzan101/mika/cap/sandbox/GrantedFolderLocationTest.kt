package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.workspace.DeviceFileEntry
import org.junit.Assert.*
import org.junit.Test

class GrantedFolderLocationTest {
    @Test fun sameNameOnDifferentVolumesOrProvidersHasDistinctLabels() {
        val external = "com.android.externalstorage.documents"
        val labels = setOf(
            folderLocation(external, "primary:Documents/Galaxy", "/folders/a"),
            folderLocation(external, "ABCD-1234:Documents/Galaxy", "/folders/b"),
            folderLocation("example.cloud", "opaque", "/folders/c"),
            folderLocation("example.cloud", "other", "/folders/d"),
        )
        assertEquals(4, labels.size)
    }

    @Test fun pagesAreBoundedAndStableAcrossProviderOrderChanges() {
        val files = (1..405).map { DeviceFileEntry("$it.txt", "/folders/a/$it.txt", false) }
        val seen = mutableListOf<DeviceFileEntry>()
        var cursor: String? = null
        do {
            val page = folderPage(files.shuffled().asSequence(), cursor, 100)
            assertTrue(page.entries.size <= 100)
            assertEquals(page.nextCursor != null, page.truncated)
            seen += page.entries
            cursor = page.nextCursor
        } while (cursor != null)
        assertEquals(files.sortedBy { it.name }, seen)
        val ambiguous = folderPage(sequenceOf(files.first(), files.first()), null, 1)
        assertTrue(ambiguous.entries.isEmpty() && ambiguous.truncated)
    }
}
