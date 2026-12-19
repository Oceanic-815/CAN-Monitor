package com.canmonitor.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test


class SmokeTest {
    @get:Rule val rule=createAndroidComposeRule<MainActivity>()
    private fun tap(text: String) {
        if (text in listOf("MONITOR","COMPARE","GRAPH","LOGGER","DASHBOARD","SETTINGS") &&
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) {
            rule.onAllNodesWithText("  ▾",substring=true).onFirst().performClick()
        }
        val node=rule.onNodeWithText(text,substring=text=="Filter")
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()

    }
    @Test fun simulationAndScreens() {
        rule.onNodeWithText("DEMO").assertIsDisplayed()
        tap("Freeze")
        tap("Resume")
        tap("Filter")
        tap("Active")
        tap("Filter")
        tap("COMPARE")
        tap("Take A")
        tap("Driver door")
        Thread.sleep(500)
        tap("Take B")
        tap("Compare")
        rule.onNode(hasText("Byte 0    B0  0 → 1") and hasAnySibling(hasText("102 · STD", substring=true))).assertExists()
        tap("GRAPH")
        tap("Choose ID  ▾")
        rule.onNodeWithText("101").performClick()
        tap("Signed")
        tap("LOGGER")
        tap("● Record")
        Thread.sleep(700)
        tap("■ Stop")
        rule.waitUntil(15000) {
            rule.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty()
        }
        tap("DASHBOARD")
        rule.onNodeWithText("Demo values",substring=true).assertExists()
        tap("SETTINGS")
        tap("USB")
        rule.onNodeWithText("No USB devices detected").assertExists()
        tap("Simulation")
        rule.waitUntil(10000) { rule.onAllNodesWithText("DEMO").fetchSemanticsNodes().isNotEmpty() }
        tap("MONITOR")
        rule.onNodeWithText("DEMO").assertExists()
    }
}
