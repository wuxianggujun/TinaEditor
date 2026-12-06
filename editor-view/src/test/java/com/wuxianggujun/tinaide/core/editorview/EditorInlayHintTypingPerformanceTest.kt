package com.wuxianggujun.tinaide.core.editorview

import android.graphics.Paint
import android.graphics.Typeface
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.textengine.RopeTextBuffer
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Deterministic cache contracts plus informational timings; never a device benchmark. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorInlayHintTypingPerformanceTest {
    @Test
    fun denseHintsKeepViewportLayoutsDuringContinuousTyping() = runScenario("dense", 160, false)

    @Test
    fun wrappedDenseHintsKeepViewportLayoutsDuringContinuousTyping() = runScenario("wrapped", 160, true)

    @Test
    fun longHintedLinesKeepViewportLayoutsDuringContinuousTyping() = runScenario("long-line", 2048, true)

    private fun runScenario(name: String, lineLength: Int, wordWrap: Boolean) {
        val lineCount = 128
        val visibleLines = 32
        val samples = 80
        val line = "call(1);".padEnd(lineLength, ' ')
        val buffer = RopeTextBuffer(List(lineCount) { line }.joinToString("\n"))
        val state = EditorState(buffer, config = EditorConfig(wordWrap = wordWrap))
        val cache = EditorLineLayoutCache()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = 20f
        }
        state.updateMetrics(24f, 10f, 800f, 600f, 0f)
        val hints = (0 until lineCount).flatMap { row ->
            (1..8).map { index -> EditorInlayHint(row, index * 10, "value:", EditorInlayHintKind.PARAMETER) }
        }
        state.replaceInlayHintsInLines(0 until lineCount, hints, buffer.version)
        buffer.addChangeListener { cache.applyTextChange(it, it.documentVersion) }
        fun layout(row: Int) = cache.getPrefixLayout(state, row, buffer.getLine(row), buffer.version, paint)
        val viewport = (0 until visibleLines).map(::layout)
        val originalHints = state.inlayHintsByLine
        val originalLayoutVersion = state.inlayHintsVersion
        val followingRow = state.visualLineForDocLine(visibleLines)
        val durations = mutableListOf<Long>()
        var hits = 0
        try {
            repeat(samples) { iteration ->
                val start = System.nanoTime()
                if (iteration % 2 == 0) buffer.insert(buffer.length, "x")
                else buffer.delete(buffer.length - 1, buffer.length)
                val current = (0 until visibleLines).map(::layout)
                val edited = layout(lineCount - 1)
                val elapsed = System.nanoTime() - start
                if (iteration >= 16) durations += elapsed
                for (row in 0 until visibleLines) {
                    if (current[row] === viewport[row]) hits++
                    assertThat(current[row]).isSameInstanceAs(viewport[row])
                }
                assertThat(edited.inlayHintPlacements).hasSize(8)
                assertThat(state.inlayHintsByLine).isSameInstanceAs(originalHints)
                assertThat(state.inlayHintsVersion).isEqualTo(originalLayoutVersion)
                assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
                assertThat(state.visualLineForDocLine(visibleLines)).isEqualTo(followingRow)
            }
            val sorted = durations.sorted()
            val report = """{"scenario":"$name","documentLines":$lineCount,"lineLength":$lineLength,"hints":${hints.size},"edits":$samples,"unchangedLayoutHits":$hits,"unchangedLayoutRequests":${visibleLines * samples},"p50Nanos":${sorted[sorted.size / 2]},"p95Nanos":${sorted[(sorted.size - 1) * 95 / 100]},"maxNanos":${sorted.last()}}"""
            println(report)
            System.getenv("TINA_EDITOR_BENCHMARK_OUTPUT")?.takeIf { it.isNotBlank() }?.let { directory ->
                File(directory).mkdirs()
                File(directory, "$name.json").writeText(report + "\n", Charsets.UTF_8)
            }
            assertThat(hits).isEqualTo(visibleLines * samples)
        } finally {
            state.close()
        }
    }
}
