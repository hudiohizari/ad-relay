package dev.hizari.adrelay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadmeTest {
    private val readme = File("../README.md").readText()

    @Test
    fun everyRuleInTheReadmeIsRight() {
        val blocks = Regex("```json\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(readme).map { it.groupValues[1] }.toList()
        val inline = Regex("`(\\{ \".*?\\})`").findAll(readme).map { it.groupValues[1] }.filter { "interstitial" in it || "looks" in it }.toList()
        assertTrue(blocks.size == 3 && inline.size == 2, "found ${blocks.size} blocks and $inline")
        // A country's text may name groups whose cards are in the other one.
        for (text in blocks + inline) assertEquals(emptyList(), AdRules.check(text), text)
    }

    @Test
    fun theReadmeNamesEveryTextAndTime() {
        for (name in BUILT_IN_TEXTS.keys) assertTrue("`$name`" in readme, name)
        for (name in listOf("closeAfter", "rewardAfter", "closeOnTap", "rewardOnTap", "closeOnReturn", "interstitialWait", "rewardedWait", "retryAfter", "keepFor")) assertTrue("$name`" in readme, name)
    }
}
