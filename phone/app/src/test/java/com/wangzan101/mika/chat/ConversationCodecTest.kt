package com.wangzan101.mika.chat

import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.agent.GeneratedVideo
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.learn.memory.MemoryNote
import com.wangzan101.mika.core.learn.memory.NoteKind
import com.wangzan101.mika.core.learn.skills.SkillNote
import com.wangzan101.mika.core.miniapp.MiniAppMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationCodecTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 原先手写字段表写出的样子(每个字段都有;null、空列表、false 不写)。 */
    private val legacy = """[
        {"userText":"查天气","outcome":"晴","status":"succeeded","note":"n","runId":"r1","result":"success","verified":true,
         "remoteTaskId":"rt","outcomeSystemType":"sys",
         "memoryNotes":[{"kind":"added","memoryId":"m1","undoToken":"u1"},{"kind":"pending","memoryId":"m2","pendingId":"p2"}],
         "usedMemory":["m3"],"unconfirmed":["x"],"steers":["快点"],"interruptedReplies":["半句"],"finishedReplies":["整句"],
         "groups":["g"],"deskTasks":["d1"],"callId":"c1","edited":true,"editHistory":["旧"],"keptPage":"h","keptPageClosed":"closed",
         "atMs":1700000000000,
         "audios":[{"path":"/workspace/out/audio/a.mp3","durationMs":1200,"text":"稿","atMs":5}],
         "photos":[{"path":"/workspace/out/images/a.png","width":10,"height":20,"prompt":"猫","atMs":6}],
         "videos":[{"path":"/workspace/out/video/a.mp4","durationMs":3000,"width":30,"height":40,"prompt":"狗","atMs":7}],
         "miniapps":[{"id":"app","name":"记账","batch":2}],
         "skillNotes":[{"text":"学会了","draftId":"d"},{"text":"停用","suspended":"s"}],
         "files":[{"name":"a.txt","size":3,"savedAs":"Galaxy/a.txt","uri":"content://a","sha256":"abc"}]},
        {"userText":"旧记录","status":"failed","files":[{"name":"b.txt"}]},
        {"outcome":"没有 userText 的坏一轮","status":"failed"},
        "不是对象"
    ]"""

    private val expected = Turn(
        "查天气", "晴", "succeeded", note = "n", runId = "r1",
        memoryNotes = listOf(MemoryNote(NoteKind.added, "m1", "u1", null), MemoryNote(NoteKind.pending, "m2", null, "p2")),
        usedMemory = listOf("m3"),
        skillNotes = listOf(SkillNote("学会了", draftId = "d"), SkillNote("停用", suspended = "s")),
        unconfirmed = listOf("x"), result = "success", steers = listOf("快点"), interruptedReplies = listOf("半句"),
        finishedReplies = listOf("整句"), groups = listOf("g"), keptPage = "h", keptPageClosed = "closed",
        audios = listOf(GeneratedAudio("/workspace/out/audio/a.mp3", 1200, "稿", 5)),
        photos = listOf(GeneratedPhoto("/workspace/out/images/a.png", 10, 20, "猫", 6)),
        videos = listOf(GeneratedVideo("/workspace/out/video/a.mp4", 3000, 30, 40, "狗", 7)),
        miniapps = listOf(MiniAppMark("app", "记账", 2)),
        atMs = 1700000000000, verified = true, remoteTaskId = "rt", outcomeSystemType = "sys",
        deskTasks = listOf("d1"), callId = "c1", edited = true, editHistory = listOf("旧"),
    )
    private val file = SharedFile("a.txt", 3, "Galaxy/a.txt", "content://a", "abc")

    @Test fun legacyFileReadsThroughTheStore() {
        val dir = tmp.newFolder()
        File(dir, "old.json").writeText(legacy)
        val records = ConversationStore(dir).records("old")
        assertEquals(listOf(expected to listOf(file), Turn("旧记录", "", "failed") to listOf(SharedFile("b.txt"))), records)
    }

    @Test fun roundTripKeepsEveryFieldAndOmitsDefaults() {
        val records = listOf(expected to listOf(file), Turn("旧记录", "", "failed") to emptyList())
        val text = ConversationCodec.encode(records)
        assertEquals(records, ConversationCodec.decode(text))
        assertEquals("""[{"userText":"旧记录","status":"failed"}]""", ConversationCodec.encode(records.drop(1)))
    }

    @Test fun nonArrayIsUnreadable() {
        assertNull(ConversationCodec.decode("{}"))
    }
}
