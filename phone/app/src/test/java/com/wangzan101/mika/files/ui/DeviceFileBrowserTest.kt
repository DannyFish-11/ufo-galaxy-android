package com.wangzan101.mika.files.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceFileBrowserTest {
    @Test
    fun relativeSubdirReturnsNestedSubdirectoryWithoutRootPrefix() {
        assertEquals(
            "2026/Invoices",
            relativeSubdir("/folders/docs/2026/Invoices/report.pdf", "/folders/docs"),
        )
        assertEquals(
            "2026/Invoices",
            relativeSubdir("/folders/docs/2026/Invoices/report.pdf", "/folders/docs/"),
        )
    }

    @Test
    fun relativeSubdirReturnsNullForDirectChildOrOutsideRoot() {
        assertNull(relativeSubdir("/folders/docs/report.pdf", "/folders/docs"))
        assertNull(relativeSubdir("/folders/other/report.pdf", "/folders/docs"))
        assertNull(relativeSubdir("/folders/docsOther/a.pdf", "/folders/docs"))
        assertNull(relativeSubdir("/folders/docs/a.pdf", null))
    }

    @Test
    fun crumbsIntoDirectoryBuildsIntermediateSegmentsFromSearchResult() {
        val base = listOf(DeviceBreadcrumb("Download", "/folders/docs"))
        val entry = com.wangzan101.mika.core.workspace.DeviceFileEntry(
            name = "Invoices",
            path = "/folders/docs/Work/Invoices",
            isDirectory = true,
        )
        assertEquals(
            listOf(
                DeviceBreadcrumb("Download", "/folders/docs"),
                DeviceBreadcrumb("Work", "/folders/docs/Work"),
                DeviceBreadcrumb("Invoices", "/folders/docs/Work/Invoices"),
            ),
            crumbsIntoDirectory(base, "/folders/docs", entry),
        )
    }
}
