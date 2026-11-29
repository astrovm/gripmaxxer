package com.astrovm.gripmaxxer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Test

class SectionTitleUiTest : UiTestBase() {
    @Test
    fun rendersWithOrWithoutACallerModifier() {
        val label = mutableStateOf("caller modifier")
        compose.setContent {
            Column {
                SectionTitle("On the bar")
                SectionTitle("While you train", Modifier.testTag(label.value))
            }
        }
        compose.onNodeWithText("On the bar").assertIsDisplayed()
        compose.onNodeWithTag("caller modifier").assertIsDisplayed()
        compose.runOnUiThread { label.value = "updated caller modifier" }
        compose.onNodeWithTag("updated caller modifier").assertIsDisplayed()
        compose.onNodeWithTag("caller modifier").assertDoesNotExist()
    }
}
