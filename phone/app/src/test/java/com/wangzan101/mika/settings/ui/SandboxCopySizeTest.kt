package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SandboxCopySizeTest {
    // 四舍五入到 1024 的大小改写成上一档,不出现「1024 KB」「1024.0 MB」(#1030 修的是附件大小,这是设置页已用空间的那一份)
    @Test fun oneMiBMinusHalfAKibWritesMb() {
        assertEquals("1023 KB", SandboxCopy.size(1_048_063L))
        assertEquals("1.0 MB", SandboxCopy.size(1_048_064L))
        assertEquals("1.0 MB", SandboxCopy.size(1_048_575L))
        assertEquals("1.0 MB", SandboxCopy.size(1_048_576L))
    }

    @Test fun oneGiBMinusRoundingSlackWritesGb() {
        assertEquals("1023.9 MB", SandboxCopy.size(1_073_689_395L))
        assertEquals("1.0 GB", SandboxCopy.size(1_073_689_396L))
        assertEquals("1.0 GB", SandboxCopy.size(1_073_741_823L))
        assertEquals("1.0 GB", SandboxCopy.size(1_073_741_824L))
    }

    @Test fun otherSizesAreUnchanged() {
        assertEquals("0 B", SandboxCopy.size(0))
        assertEquals("1023 B", SandboxCopy.size(1023))
        assertEquals("1 KB", SandboxCopy.size(1024))
        assertEquals("1.5 GB", SandboxCopy.size(1_610_612_736L))
        assertEquals("246.2 MB", SandboxCopy.size(252_146L * 1024))
    }

    // 门槛和格式化的实际进位点之间不能有缝:边界附近逐字节扫一遍
    @Test fun nothingRoundsTo1024AroundTheBoundaries() {
        for (b in (1L shl 20) - 600 until (1L shl 20) + 600) assertFalse("$b → ${SandboxCopy.size(b)}", SandboxCopy.size(b).startsWith("1024 "))
        for (b in (1L shl 30) - 60_000L until (1L shl 30) + 60_000L) assertFalse("$b → ${SandboxCopy.size(b)}", SandboxCopy.size(b).startsWith("1024."))
    }
}
