package com.wangzan101.mika.core.frontdesk

/**
 * 前台工具里用户原话(words)的核对,由入口(聊天页、通话)给。前台给的那段只用来核对:落在用户亲口说过的哪一句里,
 * 交给后台的就是那一整句——摘片段改不了用户的意思(「不要删除那些照片」摘成「删除那些照片」也还是交整句)。
 * 一句话里有几件事也只派一件任务:后台拿到整句,按顺序都办了(见 [DeskToolExecutor] 的查重)。
 * 「落在哪一句里」统一用 [matches] 判:前台复述时改了写法(数字写法、省略几个词、标点、语言变体)也认。
 */
interface DeskWords {
    /** [fragment] 落在用户说过的哪一句里(这一轮的或之前的),返回那整句;对不上为 null。派单、补话、回答用。 */
    fun said(fragment: String): String?

    /** 只认用户这一轮说的:[fragment] 落在这一轮的话里时返回那整句,否则为 null。取消用:停一件任务得是用户此刻要停。 */
    fun saidNow(fragment: String): String?

    companion object {
        /** 这一轮不是用户开的口(前台说汇报):什么话都不认,用户的旧话不能拿来派单、补话、回答或取消。 */
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        /** 复述里至少这么大比例的相邻两字要在用户那句里出现过,才算说的是这句。 */
        const val MIN_SHARED = 0.6

        /**
         * 前台给的 [fragment] 是不是在复述用户这句 [sentence]:两边先 [normalize],是子串直接算;否则看复述里相邻两字
         * (字符二元组)有多大比例在原句里出现过,不低于 [MIN_SHARED] 就算。
         * 前台(尤其实时语音模型)听的是声音、不是那份转写,复述时数字写法、省略的词、语序小调整都常见;
         * 往原句里添了大段原句没有的话、或说的完全是另一件事,比例就上不去。
         */
        fun matches(sentence: String, fragment: String): Boolean {
            val f = normalize(fragment)
            val s = normalize(sentence)
            if (f.isEmpty() || s.isEmpty()) return false
            if (f in s) return true
            if (f.length < 2 || s.length < 2) return false
            val grams = s.windowed(2).toHashSet()
            val asked = f.windowed(2)
            return asked.count { it in grams } >= asked.size * MIN_SHARED
        }

        /**
         * 核对用的归一化:统一小写,只留字母与数字(含 CJK 表意字符),各种写法的数字统一成阿拉伯数字
         * (全角数字、中文数字「七」「十二」「两」「一百零五」)。
         */
        fun normalize(text: String): String {
            val out = StringBuilder(text.length)
            val run = StringBuilder()
            fun flush() {
                if (run.isNotEmpty()) out.append(chineseNumber(run))
                run.setLength(0)
            }
            for (c in text.lowercase()) {
                when {
                    c in CN_DIGITS || c in CN_UNITS -> run.append(c)
                    c.isDigit() -> { flush(); out.append('0' + c.digitToInt()) }
                    c.isLetterOrDigit() -> { flush(); out.append(c) }
                    else -> flush()
                }
            }
            flush()
            return out.toString()
        }

        private const val CN_DIGITS = "零〇一二两三四五六七八九"
        private const val CN_UNITS = "十百千万亿"

        private fun cnDigit(c: Char): Int = when (c) {
            '零', '〇' -> 0
            '两' -> 2
            else -> "一二三四五六七八九".indexOf(c) + 1
        }

        /** 一段连着的中文数字字:不带单位的逐位换(「二零二六」→2026),带单位的按位值算(「一百零五」→105)。 */
        private fun chineseNumber(run: CharSequence): String {
            if (run.none { it in CN_UNITS }) return run.map { cnDigit(it) }.joinToString("")
            // 单独一个大单位(「万一」的「万」)不是数,原样留
            if (run.length == 1 && run[0] != '十') return run.toString()
            var total = 0L
            var section = 0L
            var number = 0L
            for (c in run) {
                when (c) {
                    '十' -> { section += (if (number == 0L) 1 else number) * 10; number = 0 }
                    '百' -> { section += number * 100; number = 0 }
                    '千' -> { section += number * 1000; number = 0 }
                    '万' -> { total += (section + number) * 10_000; section = 0; number = 0 }
                    '亿' -> { total = (total + section + number) * 100_000_000; section = 0; number = 0 }
                    else -> number = cnDigit(c).toLong()
                }
            }
            return (total + section + number).toString()
        }
    }
}
