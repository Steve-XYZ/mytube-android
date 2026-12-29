package com.mytube.android.bench

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.ViewGroup
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Test

/** A submitted window buffer, not semantics-tree availability or physical panel timing.
 * Run separately from the no-readback frame test. No Compose test animation clock. */
@SdkSuppress(minSdkVersion = 31)
class TabLatencyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val width = 72
    private val height = 100

    private fun locate(label: String): Rect {
        val end = SystemClock.uptimeMillis() + 12000
        while (SystemClock.uptimeMillis() < end) {
            // Compose exposes virtual children. Some providers cannot search by text.
            val matches = mutableListOf<Rect>()
            fun visit(node: AccessibilityNodeInfo) {
                val labels = listOfNotNull(node.text, node.contentDescription)
                if (node.isVisibleToUser && labels.any { it.toString().contains(label) }) {
                    val rect = Rect().also(node::getBoundsInScreen)
                    if (!rect.isEmpty) matches.add(rect)
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
            }
            automation.rootInActiveWindow?.let(::visit)
            matches.maxByOrNull { it.bottom }?.let { return it }
            SystemClock.sleep(120)
        }
        error("Missing visible $label")
    }

    private fun tap(bounds: Rect): Long {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0,
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                check(automation.injectInputEvent(event, false))
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(55)
        val start = SystemClock.elapsedRealtime()
        send(MotionEvent.ACTION_UP)
        return start
    }

    private fun distance(a: IntArray, b: IntArray): Long {
        var total = 0L
        for (i in a.indices) {
            val r = Color.red(a[i]) - Color.red(b[i])
            val g = Color.green(a[i]) - Color.green(b[i])
            val blue = Color.blue(a[i]) - Color.blue(b[i])
            total += r * r + g * g + blue * blue
        }
        return total
    }

    private fun measure(window: Window, handler: Handler, label: String, target: Rect, crop: Rect) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val result = ArrayBlockingQueue<Int>(1)
        fun sample(): IntArray {
            PixelCopy.request(window, Rect(crop), bitmap, { result.offer(it) }, handler)
            check(result.poll(5, TimeUnit.SECONDS) == PixelCopy.SUCCESS)
            return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        }
        val before = sample()
        val samples = mutableListOf<Pair<Long, IntArray>>()
        val start = tap(target)
        do {
            val frame = sample()
            val time = SystemClock.elapsedRealtime() - start
            samples.add(time to frame)
            SystemClock.sleep(40)
        } while (time < 1600)
        SystemClock.sleep(160)
        val end = sample()
        val delta = distance(before, end)
        check(delta > 0) { "No visible change for $label" }
        // Two successive readbacks must be substantially closer to the settled destination.
        val matches = samples.map { distance(it.second, end) * 5 <= delta }
        val index = (1 until matches.size).firstOrNull { matches[it] && matches[it - 1] }
        val ms = index?.let { samples[it - 1].first } ?: -1L
        val gaps = samples.zipWithNext { a, b -> b.first - a.first }.sorted()
        Log.i("MyTubeBench", "stage=pixels screen=$label ms=$ms samples=${samples.size} gap_ms=${gaps.getOrNull(gaps.size / 2)}")
        bitmap.recycle()
    }

    @Test fun realTaps() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val info = automation.serviceInfo
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        val readbacks = HandlerThread("Benchmark PixelCopy").apply { start() }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                locate("Quick links")
                val tabs = listOf("Downloads", "Library", "Settings", "Browser").associateWith(::locate)
                lateinit var window: Window
                lateinit var crop: Rect
                scenario.onActivity {
                    window = it.window
                    val view = window.decorView
                    // Exclude status, bottom navigation and press ripples.
                    crop = Rect(0, view.height / 14, view.width, view.height * 3 / 4)
                }
                val expected = listOf("Quick add", "Clip 4", "Appearance", "Quick links")
                val handler = Handler(readbacks.looper)
                repeat(2) {
                    tabs.entries.forEachIndexed { index, (label, rect) ->
                        measure(window, handler, label, rect, crop)
                        locate(expected[index])
                    }
                }
                // Reference has the same surface and input/readback path, no tab composition.
                scenario.onActivity {
                    val reference = TextView(it).apply {
                        setBackgroundColor(Color.BLACK)
                        setOnClickListener {
                            isSelected = !isSelected
                            setBackgroundColor(if (isSelected) Color.WHITE else Color.BLACK)
                        }
                    }
                    it.addContentView(reference, ViewGroup.LayoutParams(-1, -1))
                }
                SystemClock.sleep(500)
                repeat(2) { measure(window, handler, "Reference", crop, crop) }
            }
        } finally {
            readbacks.quitSafely()
        }
    }
}
