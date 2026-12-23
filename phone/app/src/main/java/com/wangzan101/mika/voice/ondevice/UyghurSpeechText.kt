package com.wangzan101.mika.voice.ondevice

/**
 * Writes Arabic-script Uyghur recognition output in the Latin script (ULY) for the Latin interface,
 * using the same rules as the interface translation (`tools/uyghur/ug_latn.py`); other text stays.
 */
object UyghurSpeechText {
    /** Look-alike Arabic letters other keyboards produce, mapped to the Uyghur ones the models were trained on. */
    private val lookAlikes = mapOf('ی' to 'ي', 'ک' to 'ك', 'ه' to 'ھ', 'ہ' to 'ھ', 'ۀ' to 'ە', 'ة' to 'ە')

    private val latin = mapOf(
        'ا' to "a", 'ە' to "e", 'ب' to "b", 'پ' to "p", 'ت' to "t", 'ج' to "j", 'چ' to "ch", 'خ' to "x", 'د' to "d", 'ر' to "r",
        'ز' to "z", 'ژ' to "zh", 'س' to "s", 'ش' to "sh", 'غ' to "gh", 'ف' to "f", 'ق' to "q", 'ك' to "k", 'گ' to "g", 'ڭ' to "ng",
        'ل' to "l", 'م' to "m", 'ن' to "n", 'ھ' to "h", 'و' to "o", 'ۇ' to "u", 'ۆ' to "ö", 'ۈ' to "ü", 'ۋ' to "w", 'ې' to "ë",
        'ى' to "i", 'ي' to "y", '،' to ",", '؛' to ";", '؟' to "?",
    )
    /** Letter pairs that would read as one Latin digraph when written next to each other; an apostrophe keeps them apart. */
    private val split = setOf("n" to "g", "n" to "gh", "s" to "h", "z" to "h", "g" to "h", "c" to "h")

    /** Arabic-script Uyghur written in the Latin script (ULY); other text stays. The first letter is a capital. */
    fun toLatin(text: String): String {
        val out = StringBuilder()
        var last: String? = null
        for (raw in text) {
            val ch = lookAlikes[raw] ?: raw
            when {
                // the hamza seat is silent at the start of a word and marks a break inside one
                ch == 'ئ' -> if (last != null) out.append('\'')
                ch in latin -> {
                    val cur = latin.getValue(ch)
                    if (last != null && (last to cur) in split) out.append('\'')
                    out.append(cur)
                    last = cur.takeIf { it.first().isLetter() }
                    continue
                }
                else -> { out.append(raw); last = null }
            }
        }
        val first = out.indexOfFirst { it.isLetter() }
        if (first >= 0) out.setCharAt(first, out[first].uppercaseChar())
        return out.toString()
    }
}
