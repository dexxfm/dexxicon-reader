package net.dexxicon.reader.shared.reader.readalong.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** issue #898 */
class UnspacedScriptsTest {
    private val chinese = listOf(
        "第2章 河邊的老屋",
        "那天早上，風從河面上吹來，帶著泥土的味道。",
        "老人坐在門口，慢慢地修他的漁網。",
        "「你昨天晚上聽見鐘聲了嗎？」他問。",
        "男孩搖了搖頭，把書包放在桌子上。",
        "這座房子建於1934年，已經有很多人住過了。",
        "他的母親從廚房裡走出來，手裡拿著20個雞蛋。",
        "外面下起了雨，屋頂上的瓦片發出清脆的響聲。",
        "沒有人知道那條船後來去了哪裡。",
        "只有河水還在流，像從前一樣。",
    )

    /** The same text as the model writes it: simplified, numbers the other way, a few characters wrong. */
    private val heardChinese = listOf(
        "第二章河边的老屋",
        "那天早上风从河面上吹来带着尼土的味道",
        "老人坐在门口慢慢地修他的鱼网",
        "你昨天晚上听见钟声了吗他问",
        "男孩摇了摇头把书包放在桌子上",
        "这座房子建于一九三四年已经有很多人住过了",
        "他的母亲从厨房里走出来手里拿着二十个鸡蛋",
        "外面下起了雨屋顶上的瓦片发出清脆的想声",
        "没有人知道那条船后来去了哪里",
        "只有河水还在流像从前一样",
    )

    /** Stands in for the phone's own traditional to simplified conversion. */
    private val simplify: (String) -> String = { text ->
        val from = "邊風來帶著門慢漁網聽見鐘聲嗎問搖頭書這於經過親廚裡雞蛋發響沒條後從樣個"
        val to = "边风来带着门慢渔网听见钟声吗问摇头书这于经过亲厨里鸡蛋发响没条后从样个"
        text.map { c -> from.indexOf(c).let { if (it < 0) c else to[it] } }.joinToString("")
    }

    /** Heard a character or two at a time, a quarter of a second each. */
    private fun said(lines: List<String>, from: Double = 0.0): List<HeardWord> {
        var at = from
        return lines.flatMap { it.chunked(2) }.map { part ->
            HeardWord(part, at, at + part.length * 0.25).also { at += part.length * 0.25 }
        }
    }

    @Test
    fun chineseIsComparedACharacterAtATime() {
        assertEquals("你昨天听见了吗".map { it.toString() }, ReadAlongWords.of("「你昨天听见了吗？」", "zh"))
        assertEquals(listOf("用", "iphone", "看", "书"), ReadAlongWords.of("用iPhone看书", "zh"))
    }

    @Test
    fun digitsAreReadAsNumerals() {
        fun zh(text: String) = ReadAlongWords.of(text, "zh-CN").joinToString("")
        assertEquals("一九三四年", zh("1934年"))
        assertEquals("二十个", zh("20个"))
        assertEquals("二十一", zh("２１"))
        assertEquals("一百〇五", zh("105"))
        assertEquals("一百一十", zh("110"))
        assertEquals("三千", zh("3000"))
        assertEquals("千九百三十四年", ReadAlongWords.of("1934年", "ja").joinToString(""))
        assertEquals("百五", ReadAlongWords.of("105", "ja").joinToString(""))
    }

    @Test
    fun aTraditionalBookMatchesSimplifiedWords() {
        val piece = ReadAlongMatcher(chinese, "zh", simplify).match(said(heardChinese, from = 30.0), track = 1)
        assertEquals(chinese.indices.toList(), piece.times.map { it.sentence })
        assertEquals(piece.spanned, piece.matched)
        // The second sentence starts where its first character was heard.
        val first = heardChinese[0].length * 0.25
        assertEquals(30.0 + first, piece.times[1].begin, 0.3)
        assertTrue(piece.times.zipWithNext().all { (a, b) -> a.end <= b.begin + 0.3 })
    }

    @Test
    fun aWholeLineHeardAsOneWordStillMatches() {
        var at = 0.0
        val lines = heardChinese.map { line -> HeardWord(line, at, at + line.length * 0.25).also { at = it.end } }
        assertEquals(chinese.size, ReadAlongMatcher(chinese, "zh", simplify).match(lines, track = 0).matched)
    }

    @Test
    fun anotherChineseTextMatchesNothing() {
        val other = listOf("春天的花园里开满了各种颜色的花", "孩子们在草地上放风筝一直玩到太阳下山", "晚饭以后大家坐在院子里听爷爷讲过去的故事")
        assertEquals(0, ReadAlongMatcher(chinese, "zh", simplify).match(said(other), track = 0).matched)
    }

    @Test
    fun japaneseMatches() {
        val book = listOf("川のそばに古い家がありました。", "朝になると、風が水の上をわたってきます。", "「昨日の夜、鐘の音を聞きましたか」と老人が言いました。", "少年は首をふって、本を机の上に置きました。")
        val heard = listOf("川のそばに古い家がありました", "朝になると風が水の上を渡ってきます", "昨日の夜鐘の音を聞きましたかと老人が言いました", "少年は首を振って本を机の上に置きました")
        assertEquals(book.size, ReadAlongMatcher(book, "ja").match(said(heard), track = 0).matched)
    }

    @Test
    fun thaiMatchesWithoutItsMarks() {
        val book = listOf("บ้านเก่าหลังหนึ่งอยู่ริมแม่น้ำ", "ตอนเช้าลมพัดมาจากแม่น้ำพร้อมกลิ่นดิน", "ชายชรานั่งซ่อมแหอยู่หน้าประตู")
        assertEquals(book.size, ReadAlongMatcher(book, "th").match(said(book), track = 0).matched)
    }

    @Test
    fun arabicVowelMarksDontMatter() {
        assertEquals(ReadAlongWords.of("كتاب الطريق", "ar"), ReadAlongWords.of("كِتَابُ الطَّرِيقِ", "ar"))
        // Hindi keeps its vowel signs, inside the word.
        assertEquals(listOf("हिन्दी", "किताब"), ReadAlongWords.of("हिन्दी किताब।", "hi"))
    }

    @Test
    fun aLineRepeatedOverAndOverIsLeftOut() {
        val line = "谢谢大家的收看我们下次再见"
        val heard = Array(line.length * 4) { line[it % line.length].toString() }
        assertTrue(ReadAlongMatcher.repeatedRuns(heard, longest = 40, atLeast = 30).all { it })
    }
}
