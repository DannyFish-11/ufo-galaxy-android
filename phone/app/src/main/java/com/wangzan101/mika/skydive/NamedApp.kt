package com.wangzan101.mika.skydive

/**
 * 话里提到了手机上哪些 App:[apps] 是(包名, 名字),返回名字(每个 App 一个,按话里出现的先后)。
 * 「微信读书」不会同时算成「微信」;名字短于两个字的不算(太容易误中)。
 * 只说「提到了」,要不要打开由 Skydive 按整句话的意思决定(「别打开微信」「把字体设置大一点」都会提到 App 名)。
 */
internal fun mentionedApps(text: String, apps: List<Pair<String, String>>): List<String> {
    val taken = mutableListOf<IntRange>()
    val found = mutableListOf<Triple<Int, String, String>>()
    for ((pkg, raw) in apps.sortedByDescending { it.second.trim().length }) {
        val label = raw.trim()
        if (label.length < 2) continue
        var at = text.indexOf(label, ignoreCase = true)
        while (at >= 0) {
            val range = at until at + label.length
            if (taken.none { it.first <= range.last && range.first <= it.last }) {
                taken += range
                found += Triple(at, pkg, label)
            }
            at = text.indexOf(label, at + label.length, ignoreCase = true)
        }
    }
    return found.sortedBy { it.first }.distinctBy { it.second }.map { it.third }
}

/** 交给 Skydive 的话:用户原话,提到了装着的 App 时补一句它们在这台手机上叫什么。 */
internal fun withAppHint(text: String, mentioned: List<String>): String =
    if (mentioned.isEmpty()) text
    else "$text\n\n(Installed on this phone, as named here: ${mentioned.joinToString(", ")}. If the request needs one opened and it is not on screen, use Cmd+Space.)"
