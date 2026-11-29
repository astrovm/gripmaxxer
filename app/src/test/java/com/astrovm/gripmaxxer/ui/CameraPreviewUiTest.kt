package com.astrovm.gripmaxxer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.astrovm.gripmaxxer.camera.CameraFrame
import com.astrovm.gripmaxxer.tracking.Joint
import com.astrovm.gripmaxxer.tracking.Point
import com.astrovm.gripmaxxer.tracking.Pose
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

class CameraPreviewUiTest : UiTestBase() {

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun thePreviewMirrorsTheImageAndJointsTogether() {
        val teal = Color(0xff166a68)
        val violet = Color(0xff41367b)
        val bone = Color(0xfff02e48)
        val image = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                image.setPixel(x, y, if (x < 24) 0xff166a68.toInt() else 0xff41367b.toInt())
            }
        }
        val pose = Pose(mapOf(
            Joint.LEFT_SHOULDER to Point(12f, 20f),
            Joint.RIGHT_SHOULDER to Point(33f, 20f),
        ))
        val preview = mutableStateOf(CameraFrame(pose, 0L, 48, 64, image))
        val tag = mutableStateOf("preview")
        compose.setContent {
            Box(Modifier.size(120.dp, 160.dp)) {
                CameraPreview(preview.value, bone, Modifier.testTag(tag.value))
            }
        }
        val original = compose.onNodeWithTag("preview")
        val pixels = original.captureToImage().toPixelMap()
        fun colorAt(x: Float, y: Float) = pixels[(x * pixels.width).toInt(), (y * pixels.height).toInt()]
        assertEquals(violet, colorAt(0.2f, 0.7f))
        assertEquals(teal, colorAt(0.8f, 0.7f))
        assertEquals(Color.White, colorAt(0.75f, 0.3125f))
        assertEquals(Color.White, colorAt(0.3125f, 0.3125f))
        assertEquals(bone, colorAt(0.6f, 0.3125f))

        // A modifier change must reach the preview even if the frame and pose did not change.
        compose.runOnUiThread { tag.value = "updated preview" }
        val node = compose.onNodeWithTag("updated preview")
        node.assertExists()
        original.assertDoesNotExist()

        compose.runOnUiThread { preview.value = CameraFrame(null, 0L, 48, 64, image) }
        advance()
        val unobstructed = node.captureToImage().toPixelMap()
        assertEquals(teal, unobstructed[(0.6f * unobstructed.width).toInt(), (0.3125f * unobstructed.height).toInt()])

        compose.runOnUiThread { preview.value = CameraFrame(null, 0L, 48, 64, null) }
        advance()
        node.assertDoesNotExist()
    }
}
