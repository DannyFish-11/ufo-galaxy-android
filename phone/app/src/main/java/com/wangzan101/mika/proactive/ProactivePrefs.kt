package com.wangzan101.mika.proactive

import android.content.SharedPreferences

/**
 * 主动能力的几项小状态:打开功能的时间、上次锁屏的时间、去重表(只有通知键的哈希和时间,不含通知内容,也没有原始的键)、
 * 用户同意过的服务商 id 与模型名;几个子开关和 App 名单是不是自动选的;归纳里还没落盘的删除([LearnPurges]:
 * 包名、「敏感类」这个记号,和单删的那些——话题、句子的随机编号,某天某周某月的日子,联系人的身份 id。
 * 联系人的身份 id 是从 App 和会话名算出来的哈希,和去重表里通知键的哈希是一类东西:没有名字本身,但不是随机的);
 * 今天的提醒对话是哪一个(对话 id 和日子)。收件箱、判定结果都不落盘;
 * 通知文字只在用户点开提醒时写进那个对话(见 [NoticeTalks]),不在这里。
 */
class ProactivePrefs(private val prefs: SharedPreferences) : LearnPurges, AllowRevokes {
    var enabledAtMs: Long
        get() = prefs.getLong(ENABLED_AT, 0L)
        set(v) { prefs.edit().putLong(ENABLED_AT, v).apply() }

    var lastLockedAtMs: Long
        get() = prefs.getLong(LAST_LOCKED_AT, 0L)
        set(v) { prefs.edit().putLong(LAST_LOCKED_AT, v).apply() }

    var dedup: String?
        get() = prefs.getString(DEDUP, null)
        set(v) { prefs.edit().putString(DEDUP, v).apply() }

    fun clearDedup() { prefs.edit().remove(DEDUP).apply() }

    /** 以前打开时要确认发给哪个模型,记在这两项里;现在开着就用选好的模型,旧记录动开关时删掉。 */
    fun clearOldConsent() { prefs.edit().remove(CONSENT_PROVIDER).remove(CONSENT_MODEL).apply() }

    /** 用户自己改过「读取这些 App」没有;改过就不再自动选。 */
    var appsEdited: Boolean
        get() = prefs.getBoolean(APPS_EDITED, false)
        set(v) { prefs.edit().putBoolean(APPS_EDITED, v).apply() }

    /** 名单是打开时自动选的、用户还没改过:这时收到消息类通知的 App 自动加进名单。 */
    var appsAuto: Boolean
        get() = prefs.getBoolean(APPS_AUTO, false)
        set(v) { prefs.edit().putBoolean(APPS_AUTO, v).apply() }

    /** 今天的提醒对话(见 [NoticeTalks]):对话 id,和它是哪一天开的(本地日期的纪元日)。没开过为 null。 */
    var hintTalk: Pair<String, Long>?
        get() {
            val id = prefs.getString(HINT_TALK_ID, null) ?: return null
            return id to prefs.getLong(HINT_TALK_DAY, Long.MIN_VALUE)
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(HINT_TALK_ID).remove(HINT_TALK_DAY) else e.putString(HINT_TALK_ID, v.first).putLong(HINT_TALK_DAY, v.second)
            e.apply()
        }

    /** 话题池上还没做成的删除、合并(见 [LearnPurges]),按记下的先后。 */
    override var topicPurges: Set<String>
        get() = ordered(LEARN_PURGE_TOPICS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_TOPICS, v).commit() }

    /** 联系人上还没做成的,按记下的先后。 */
    override var contactPurges: Set<String>
        get() = ordered(LEARN_PURGE_CONTACTS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_CONTACTS, v).commit() }

    /** 两份一次落盘:中间进程没了也不会只记上一半。 */
    override fun addToTopicsAndContacts(mark: String) {
        prefs.edit()
            .putOrdered(LEARN_PURGE_TOPICS, topicPurges - mark + mark)
            .putOrdered(LEARN_PURGE_CONTACTS, contactPurges - mark + mark)
            .commit()
    }

    /**
     * 按记下的先后读出来。偏好里的字符串集合不保先后,所以先后另存成一行一个的字符串([key] 加 [ORDER]),和集合一起写。
     * 两样对不上时(只认集合的旧版本后来又改过)只认集合,先后就没有了。
     */
    private fun ordered(key: String): Set<String> {
        val set = prefs.getStringSet(key, null)?.toSet().orEmpty()
        val order = prefs.getString(key + ORDER, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        return if (order.size == set.size && order.toSet() == set) LinkedHashSet(order) else set
    }

    private fun SharedPreferences.Editor.putOrdered(key: String, v: Set<String>): SharedPreferences.Editor =
        putStringSet(key, HashSet(v)).putString(key + ORDER, v.joinToString("\n"))

    /** 句子和各级归纳上还没落盘的删除(包名,和单删的记号:句子的编号、某天某周某月的日子)。 */
    override var digestPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_DIGEST, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_DIGEST, HashSet(v)).commit() }

    /** 通知原文上还没落盘的按 App 删除(包名)。 */
    override var journalPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_JOURNAL, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_JOURNAL, HashSet(v)).commit() }

    /** 用户选了「不读」、名单文件没写成的 App(只有包名);启动时补做([AllowEdits.replay])。 */
    override var allowRevoked: Set<String>
        get() = prefs.getStringSet(ALLOW_REVOKED, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(ALLOW_REVOKED, HashSet(v)).commit() }

    companion object {
        const val FILE = "proactive"
        private const val ENABLED_AT = "enabled_at_ms"
        private const val LAST_LOCKED_AT = "last_locked_at_ms"
        private const val DEDUP = "dedup_v2"
        // 键名里只写着判定,存的是判定和归纳共用的那一份同意
        private const val CONSENT_PROVIDER = "triage_consent_provider"
        private const val CONSENT_MODEL = "triage_consent_model"
        private const val APPS_EDITED = "apps_edited"
        private const val APPS_AUTO = "apps_auto"
        private const val LEARN_PURGE_TOPICS = "learn_purge_topics"
        /** 记着的那些的先后(见 [ordered]):键名是集合的键加上它。 */
        private const val ORDER = "_order"
        private const val HINT_TALK_ID = "hint_talk_id"
        private const val HINT_TALK_DAY = "hint_talk_day"
        private const val LEARN_PURGE_CONTACTS = "learn_purge_contacts"
        private const val LEARN_PURGE_DIGEST = "learn_purge_digest"
        private const val LEARN_PURGE_JOURNAL = "learn_purge_journal"
        private const val ALLOW_REVOKED = "allow_revoked"
    }
}
