package com.doubaohsk.overlay

import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

object PinyinHelperUtil {
    private val format = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITH_TONE_MARK
        vCharType = HanyuPinyinVCharType.WITH_U_UNICODE
    }

    fun toPinyin(text: String): String {
        val sb = StringBuilder()
        var lastWasCjk = false
        for (ch in text) {
            if (isChineseChar(ch)) {
                val arr = runCatching {
                    PinyinHelper.toHanyuPinyinStringArray(ch, format)
                }.getOrNull()
                val py = arr?.firstOrNull() ?: ch.toString()
                if (sb.isNotEmpty() && lastWasCjk) sb.append(' ')
                sb.append(py)
                lastWasCjk = true
            } else {
                sb.append(ch)
                lastWasCjk = false
            }
        }
        return sb.toString().trim()
    }

    fun isChineseChar(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF)
    }

    fun containsEnoughChinese(text: String, minChars: Int = 2): Boolean {
        var count = 0
        for (ch in text) {
            if (isChineseChar(ch)) {
                count++
                if (count >= minChars) return true
            }
        }
        return false
    }
}
