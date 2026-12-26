package io.github.otoha.mobile

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AutoBackupPolicyTest {
    @Test fun snapshotNamesUseIsoDate() {
        assertEquals("otoha-backup-2026-12-27.json",
            AutoBackupPolicy.snapshotName(LocalDate.of(2026, 12, 27)))
    }

    @Test fun pruneKeepsNewestSevenSnapshotsAndIgnoresOtherFiles() {
        val names = (1..10).map { "otoha-backup-2026-12-%02d.json".format(it) } +
            listOf(AutoBackupPolicy.LATEST_NAME, "notes.txt", "otoha-backup-manual.json")
        assertEquals(
            listOf(
                "otoha-backup-2026-12-01.json",
                "otoha-backup-2026-12-02.json",
                "otoha-backup-2026-12-03.json",
            ),
            AutoBackupPolicy.snapshotsToPrune(names),
        )
        assertEquals(emptyList<String>(),
            AutoBackupPolicy.snapshotsToPrune(names.take(7)))
    }

    @Test fun contentHashIsStableAndSensitive() {
        assertEquals(AutoBackupPolicy.contentHash("{}"), AutoBackupPolicy.contentHash("{}"))
        assertNotEquals(AutoBackupPolicy.contentHash("{}"), AutoBackupPolicy.contentHash("[]"))
    }
}
