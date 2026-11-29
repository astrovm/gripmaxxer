package com.astrovm.gripmaxxer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Test

class SectionTitleUiTest : UiTestBase() {
    @Test
    fun rendersWithOrWithoutACallerModifier() {
        compose.setContent {
            Column {
                SectionTitle("On the bar")
                SectionTitle("While you train", Modifier.testTag("caller modifier"))
            }
        }
        compose.onNodeWithText("On the bar").assertIsDisplayed()
        compose.onNodeWithTag("caller modifier").assertIsDisplayed()
    }
}
