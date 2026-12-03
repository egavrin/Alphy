package com.alpha.assistant.ui

import com.alpha.assistant.R
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/** Views plan R8: the settings row «Лицензии» shows the credit of the textures of the stored scenes and the licence of three.js. */
class LicensesWorkflowTest {
    private val fixture = ShellFixture("licenses")
    private val robot = ShellRobot("licenses")

    @After fun remove() = fixture.remove()

    @Test fun theLicencesRowShowsTheTextureCreditAndTheThreeJsLicence() {
        fixture.install()
        fixture.launch().use { scenario ->
            robot.waitUntil { !checkNotNull(fixture.model).loading }
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.settings))
            robot.awaitDrawerClosed(scenario)
            // The row is the last one of the list of sections.
            while (robot.find("Лицензии")?.isVisibleToUser != true && robot.scrollForward()) Unit
            robot.click("Лицензии")
            robot.waitFor("Карты в 3D-сценах")
            robot.waitFor("Solar System Scope, CC BY 4.0, https://www.solarsystemscope.com/textures/. " +
                "Некоторые области некоторых планет — придуманный рельеф.")
            robot.waitFor("three.js")
            robot.waitUntil { robot.texts().any { it.contains("Permission is hereby granted, free of charge") } }
            assertTrue(robot.texts().none { it.contains("Alphy test drawing") })
            // The base model and the head of the local decision model.
            // The licence texts are taller than the screen, so the check reads the composition, not the visible nodes.
            for (title in listOf("Модель решений: mmBERT-small", "Модель решений: Laya")) robot.waitUntil { robot.composedText(scenario, title) }
        }
    }
}
