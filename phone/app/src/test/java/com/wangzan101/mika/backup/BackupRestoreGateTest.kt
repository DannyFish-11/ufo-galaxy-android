package com.wangzan101.mika.backup

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 进程里的恢复标记:导入成功之前为空,成功之后一直留着(到进程结束)。
 * 一个测试里按先后断言:标记是进程级的,别的测试先跑起来也会改到它。
 */
class BackupRestoreGateTest {
    private val manifest = BackupManifest(appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0, entries = emptyList())

    @Test fun marksTheRestoredBackupFromTheMomentAnImportSucceeds() {
        assertNull(BackupRestoreGate.restored.value)
        BackupRestoreGate.markRestored(manifest)
        assertSame(manifest, BackupRestoreGate.restored.value)
    }
}
