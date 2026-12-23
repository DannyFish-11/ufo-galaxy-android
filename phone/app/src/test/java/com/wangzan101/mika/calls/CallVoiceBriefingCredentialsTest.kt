package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.VoiceModelError
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** 语音交代任务到哪儿取凭据：迁到目录之后档案编号是目录模型编号，旧档案库里查不到。 */
class CallVoiceBriefingCredentialsTest {
    private val credentials = VolcRealtimeCredentials(apiKey = "sk-test")
    private val catalogProfile = CallVoiceProfile(id = "doubao-realtime-voice", name = "豆包", model = "doubao-realtime-voice")

    @Test fun afterMigrationReadsTheCatalogEvenThoughTheLegacyStoreHasNoSuchProfile() {
        val got = briefingCredentials(migrated = true, profile = catalogProfile, legacy = { null }, catalog = { credentials })

        assertSame(credentials, got)
    }

    @Test fun beforeMigrationReadsTheLegacyStoreByProfileId() {
        val legacy = { id: String -> if (id == "default") credentials else null }

        assertSame(credentials, briefingCredentials(migrated = false, profile = catalogProfile.copy(id = "default"), legacy = legacy,
            catalog = { throw AssertionError("the catalog is not read before migration") }))
        assertNull(briefingCredentials(migrated = false, profile = catalogProfile, legacy = legacy, catalog = { credentials }))
    }

    @Test fun noRealtimeModelSelectedMeansNotConfigured() {
        assertNull(briefingCredentials(migrated = true, profile = catalogProfile, legacy = { credentials },
            catalog = { throw VoiceModelError.IncompleteConfig("nothing selected") }))
    }
}
