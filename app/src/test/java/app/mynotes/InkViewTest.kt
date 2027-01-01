package app.mynotes

import android.view.MotionEvent
import app.mynotes.domain.Stroke
import app.mynotes.ui.ink.InkView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class InkViewTest {
    @Test fun aQuickStrokeReachesThePlaceWhereTheFingerLeft() {
        val v = InkView(app); v.layout(0, 0, 1000, 1000)
        fun touch(a: Int, x: Float, y: Float) = MotionEvent.obtain(0, 0, a, x, y, 0).also { v.dispatchTouchEvent(it); it.recycle() }
        touch(MotionEvent.ACTION_DOWN, 100f, 100f); touch(MotionEvent.ACTION_MOVE, 300f, 100f); touch(MotionEvent.ACTION_UP, 900f, 100f)
        val p = (v.doc.marks.single() as Stroke).pts
        // Down at 100, moved to 300, left at 900: the last part is three times as long as the first.
        assertEquals(3f, (p[6] - p[3]) / (p[3] - p[0]), 0.05f); assertEquals(9, p.size)
    }
}
