package com.astrovm.gripmaxxer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.astrovm.gripmaxxer.tracking.Exercise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SetEditorUiTest : UiTestBase() {

    private data class ScrollParent(val request: (Int) -> Unit) : ModifierNodeElement<ScrollParent.Node>() {
        class Node(var request: (Int) -> Unit) : Modifier.Node(), BringIntoViewModifierNode {
            override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
                if (boundsProvider() != null) request(childCoordinates.size.height)
            }
        }

        override fun create() = Node(request)
        override fun update(node: Node) {
            node.request = request
        }
    }

    @Test
    fun requestsTheWholeEditorOnlyWhenAFieldHasFocusAndTheKeyboardIsVisible() {
        lateinit var view: View
        var editorHeight = 0
        val requests = mutableListOf<Int>()
        compose.setContent {
            view = LocalView.current
            Box(Modifier.then(ScrollParent(requests::add)).onSizeChanged { editorHeight = it.height }) {
                SetEditor(Exercise.PULL_UP, existing = null, onSave = { _, _ -> }, onDelete = null, onCancel = {})
            }
        }
        fun showKeyboard(visible: Boolean) {
            compose.runOnUiThread {
                val ime = WindowInsetsCompat.Type.ime()
                ViewCompat.dispatchApplyWindowInsets(
                    view,
                    WindowInsetsCompat.Builder().setVisible(ime, visible)
                        .setInsets(ime, Insets.of(0, 0, 0, if (visible) 300 else 0))
                        .build(),
                )
            }
            advance()
        }
        fun wholeEditorRequests() = compose.runOnIdle { requests.count { it == editorHeight } }
        compose.runOnIdle { assertTrue(editorHeight > 0) }
        showKeyboard(true)
        assertEquals(0, wholeEditorRequests())
        showKeyboard(false)
        compose.onNode(hasSetTextAction() and hasText("Reps")).performSemanticsAction(SemanticsActions.RequestFocus)
        advance()
        assertEquals(0, wholeEditorRequests())
        showKeyboard(true)
        assertEquals(1, wholeEditorRequests())
    }
}
