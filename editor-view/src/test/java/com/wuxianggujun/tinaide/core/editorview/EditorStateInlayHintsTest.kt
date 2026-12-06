package com.wuxianggujun.tinaide.core.editorview

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.textengine.RopeTextBuffer
import com.wuxianggujun.tinaide.core.textengine.TextBuffer
import com.wuxianggujun.tinaide.core.textengine.TextChangeListener
import java.util.concurrent.Executor
import org.junit.Test

class EditorStateInlayHintsTest {
    @Test
    fun typingAndBackspacingAfterHintOnSameLine_shouldKeepHintsAndLayoutGeneration() {
        val buffer = RopeTextBuffer("call(1);")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 5, "value:", EditorInlayHintKind.PARAMETER)
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)
        val hintsByLine = state.inlayHintsByLine
        val layoutGeneration = state.inlayHintsVersion

        repeat(4) {
            buffer.insert(buffer.length, "x")
            assertThat(state.inlayHintsByLine).isSameInstanceAs(hintsByLine)
            assertThat(state.inlayHints).containsExactly(hint)
            assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
            assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)
            buffer.delete(buffer.length - 1, buffer.length)
            assertThat(state.inlayHintsByLine).isSameInstanceAs(hintsByLine)
            assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
            assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)
        }
    }

    @Test
    fun replacingArgument_shouldKeepItsLabelAndMoveLaterHint() {
        val buffer = RopeTextBuffer("call(1, 2)")
        val state = EditorState(buffer)
        val first = EditorInlayHint(0, 5, "first:", EditorInlayHintKind.PARAMETER)
        val second = EditorInlayHint(0, 8, "second:", EditorInlayHintKind.PARAMETER)
        state.replaceInlayHintsInLines(0..0, listOf(first, second), buffer.version)

        buffer.replace(5, 6, "123")

        assertThat(state.inlayHints).containsExactly(first, second.copy(column = 10)).inOrder()
        assertThat(state.inlayHintsByLine[0]).containsExactlyElementsIn(state.inlayHints).inOrder()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
        val layoutGeneration = state.inlayHintsVersion
        state.replaceInlayHintsInLines(0..0, listOf(first, second.copy(column = 10)), buffer.version)
        assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)

        buffer.replace(5, 8, "1")

        assertThat(state.inlayHints).containsExactly(first, second).inOrder()
    }

    @Test
    fun replacingAcrossAnchors_shouldDropOnlyInteriorHints() {
        val buffer = RopeTextBuffer("call(1, 2, 3)")
        val state = EditorState(buffer)
        val hints = listOf(5, 8, 11).map { column ->
            EditorInlayHint(0, column, "parameter-$column:", EditorInlayHintKind.PARAMETER)
        }
        state.replaceInlayHintsInLines(0..0, hints, buffer.version)

        buffer.replace(6, 10, "x")

        assertThat(state.inlayHints).containsExactly(hints[0], hints[2].copy(column = 8)).inOrder()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun deletingPrefix_shouldMoveHintBackByUtf16Columns() {
        val buffer = RopeTextBuffer("😀call(1)")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 7, "value:", EditorInlayHintKind.PARAMETER)
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)

        buffer.delete(0, 2)

        assertThat(state.inlayHints).containsExactly(hint.copy(column = 5))
    }

    @Test
    fun splittingHintedLine_shouldKeepPrefixAndMoveSuffixHints() {
        val buffer = RopeTextBuffer("call(1, 2)\ntail")
        val state = EditorState(buffer)
        val first = EditorInlayHint(0, 5, "first:", EditorInlayHintKind.PARAMETER)
        val second = EditorInlayHint(0, 8, "second:", EditorInlayHintKind.PARAMETER)
        val tail = EditorInlayHint(1, 4, ": int", EditorInlayHintKind.TYPE)
        state.replaceInlayHintsInLines(0..1, listOf(first, second, tail), buffer.version)

        buffer.insert(7, "\n  ")

        assertThat(state.inlayHints)
            .containsExactly(first, second.copy(line = 1, column = 3), tail.copy(line = 2)).inOrder()
        assertThat(state.inlayHintsByLine.keys).containsExactly(0, 1, 2)
    }

    @Test
    fun joiningHintedLines_shouldMergeBothHintBucketsAndRebaseSuffixColumns() {
        val buffer = RopeTextBuffer("call(1,\n    2)")
        val state = EditorState(buffer)
        val first = EditorInlayHint(0, 5, "first:", EditorInlayHintKind.PARAMETER)
        val second = EditorInlayHint(1, 4, "second:", EditorInlayHintKind.PARAMETER)
        state.replaceInlayHintsInLines(0..1, listOf(first, second), buffer.version)

        buffer.delete(7, 8)

        val joinedHints = listOf(first, second.copy(line = 0, column = 11))
        assertThat(state.inlayHints).containsExactlyElementsIn(joinedHints).inOrder()
        assertThat(state.inlayHintsByLine.keys).containsExactly(0)
        assertThat(state.inlayHintsByLine[0]).containsExactlyElementsIn(joinedHints).inOrder()
    }

    @Test
    fun joiningCoincidentAnchors_shouldNotDoubleTheirVirtualWidth() {
        val buffer = RopeTextBuffer("a\nb")
        val state = EditorState(buffer)
        val first = EditorInlayHint(0, 1, ": int", EditorInlayHintKind.TYPE)
        val second = first.copy(line = 1, column = 0)
        state.replaceInlayHintsInLines(0..1, listOf(first, second), buffer.version)

        buffer.delete(1, 2)

        assertThat(state.inlayHints).containsExactly(first)
        assertThat(state.inlayHintsByLine[0]).containsExactly(first)
    }

    @Test
    fun insertingAtTypeAnchor_shouldFollowExtendedIdentifierThroughUndoAndRedo() {
        val buffer = RopeTextBuffer("auto value = 1;")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 10, ": int", EditorInlayHintKind.TYPE)
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)

        buffer.insert(10, "Count")
        assertThat(state.inlayHints).containsExactly(hint.copy(column = 15))

        assertThat(buffer.undo()).isNotNull()
        assertThat(state.inlayHints).containsExactly(hint)
        assertThat(buffer.redo()).isNotNull()
        assertThat(state.inlayHints).containsExactly(hint.copy(column = 15))
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun insertingNewlineAtParameterAnchor_shouldFollowOriginalArgument() {
        val buffer = RopeTextBuffer("call(1)")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 5, "value:", EditorInlayHintKind.PARAMETER)
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)

        buffer.insert(5, "\n  ")

        assertThat(state.inlayHints).containsExactly(hint.copy(line = 1, column = 2))
        assertThat(state.inlayHintsByLine.keys).containsExactly(1)
    }

    @Test
    fun delayedSameLineEdits_shouldRebaseFromEachEventCoordinates() {
        val tasks = ArrayDeque<Runnable>()
        val buffer = RopeTextBuffer("call(1)", changeExecutor = Executor { tasks.addLast(it) })
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 5, "value:", EditorInlayHintKind.PARAMETER)
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)
        val observedHints = mutableListOf<List<EditorInlayHint>>()
        buffer.addChangeListener { observedHints += state.inlayHints }

        buffer.insert(0, "aa")
        buffer.insert(0, "\nzz")
        tasks.removeFirst().run()

        assertThat(observedHints).containsExactly(
            listOf(hint.copy(column = 7)),
            listOf(hint.copy(line = 1, column = 9)),
        ).inOrder()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun replacementWithoutCompleteText_shouldDiscardUnverifiableAnchors() {
        val buffer = RopeTextBuffer("call(1)")
        var subscriber: TextChangeListener? = null
        val partialEventBuffer = object : TextBuffer by buffer {
            override fun addChangeListener(listener: TextChangeListener) { subscriber = listener }
            override fun removeChangeListener(listener: TextChangeListener) { if (subscriber === listener) subscriber = null }
        }
        buffer.addChangeListener {
            subscriber?.onTextChanged(it.copy(newText = "", hasCompleteNewText = false))
        }
        val state = EditorState(partialEventBuffer)
        state.replaceInlayHintsInLines(0..0, listOf(EditorInlayHint(0, 5, "value:")), buffer.version)

        buffer.replace(0, buffer.length, "replacement")

        assertThat(state.inlayHints).isEmpty()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(-1L)
    }

    @Test
    fun typingAtBottom_shouldKeepTopHintsAndTheirLayoutGeneration() {
        val buffer = RopeTextBuffer("call(1)\n\nbottom")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 5, "value:")
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)
        val hintsByLine = state.inlayHintsByLine
        val layoutGeneration = state.inlayHintsVersion

        repeat(4) {
            buffer.insert(buffer.length, "x")
            assertThat(state.inlayHintsByLine).isSameInstanceAs(hintsByLine)
            assertThat(state.inlayHints).containsExactly(hint)
            assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
            assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)
        }
    }

    @Test
    fun insertingBeforeHintOnEditedLine_shouldMoveOnlyThatHint() {
        val buffer = RopeTextBuffer("call(1)\ncall(2)\ncall(3)")
        val state = EditorState(buffer)
        val hints = List(3) { EditorInlayHint(it, 5, "value:") }
        state.replaceInlayHintsInLines(0..2, hints, buffer.version)

        buffer.insert(buffer.positionToOffset(1, 5), "2")

        assertThat(state.inlayHints).containsExactly(hints[0], hints[1].copy(column = 6), hints[2]).inOrder()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun newlineInsertionAndDeletion_shouldRebaseUntouchedHints() {
        val buffer = RopeTextBuffer("call(1)\nedit\ncall(2)")
        val state = EditorState(buffer)
        val top = EditorInlayHint(0, 5, "first:")
        val bottom = EditorInlayHint(2, 5, "second:")
        state.replaceInlayHintsInLines(0..2, listOf(top, bottom), buffer.version)
        val editOffset = buffer.positionToOffset(1, 2)

        buffer.insert(editOffset, "\n\n")
        assertThat(state.inlayHints).containsExactly(top, bottom.copy(line = 4)).inOrder()
        assertThat(state.inlayHintsByLine.keys).containsExactly(0, 4)

        buffer.delete(editOffset, editOffset + 2)
        assertThat(state.inlayHints).containsExactly(top, bottom).inOrder()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun freshUnchangedResponse_shouldNotInvalidateLayoutAgain() {
        val buffer = RopeTextBuffer("call(1)\nbottom")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(0, 5, "value:")
        state.replaceInlayHintsInLines(0..0, listOf(hint), buffer.version)
        val layoutGeneration = state.inlayHintsVersion
        buffer.insert(buffer.length, "x")

        assertThat(state.replaceInlayHintsInLines(0..1, listOf(hint), buffer.version)).isTrue()
        assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)
    }

    @Test
    fun staleResponse_shouldNotOverwriteRebasedHints() {
        val buffer = RopeTextBuffer("edit\ncall(1)")
        val state = EditorState(buffer)
        val hint = EditorInlayHint(1, 5, "value:")
        state.replaceInlayHintsInLines(0..1, listOf(hint), buffer.version)
        val requestedVersion = buffer.version
        buffer.insert(2, "\n")

        assertThat(state.replaceInlayHintsInLines(0..1, listOf(hint), requestedVersion)).isFalse()
        assertThat(state.inlayHints).containsExactly(hint.copy(line = 2))
    }

    @Test
    fun delayedChangeBatch_shouldUseEachEventVersionWhenRebasing() {
        val tasks = ArrayDeque<Runnable>()
        val buffer = RopeTextBuffer("edit\ncall(1)", changeExecutor = Executor { tasks.addLast(it) })
        val state = EditorState(buffer)
        val hint = EditorInlayHint(1, 5, "value:")
        state.replaceInlayHintsInLines(0..1, listOf(hint), buffer.version)
        val observedHintVersions = mutableListOf<Long>()
        buffer.addChangeListener {
            observedHintVersions += state.inlayHintsDocumentVersion
        }

        buffer.insert(2, "\n")
        buffer.insert(2, "\n")
        tasks.removeFirst().run()

        assertThat(observedHintVersions).containsExactly(1L, 2L).inOrder()
        assertThat(state.inlayHints).containsExactly(hint.copy(line = 3))
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun multiLineReplacement_shouldKeepBoundaryHintAndShiftUntouchedTail() {
        val buffer = RopeTextBuffer("top\nfirst\nsecond\ntail")
        val state = EditorState(buffer)
        val hints = List(4) { EditorInlayHint(it, 1, "hint-$it") }
        state.replaceInlayHintsInLines(0..3, hints, buffer.version)

        buffer.replace(buffer.positionToOffset(1, 1), buffer.positionToOffset(2, 3), "x")

        assertThat(state.inlayHints).containsExactly(hints[0], hints[1], hints[3].copy(line = 2)).inOrder()
        assertThat(state.inlayHintsByLine.keys).containsExactly(0, 1, 2)
    }

    @Test
    fun missingChange_shouldDiscardHintsRatherThanGuessTheirPositions() {
        val buffer = RopeTextBuffer("edit\ncall(1)")
        var subscriber: TextChangeListener? = null
        val droppingBuffer = object : TextBuffer by buffer {
            override fun addChangeListener(listener: TextChangeListener) { subscriber = listener }
            override fun removeChangeListener(listener: TextChangeListener) { if (subscriber === listener) subscriber = null }
        }
        buffer.addChangeListener { if (it.documentVersion > 1) subscriber?.onTextChanged(it) }
        val state = EditorState(droppingBuffer)
        state.replaceInlayHintsInLines(0..1, listOf(EditorInlayHint(1, 5, "value:")), buffer.version)
        buffer.insert(2, "\n")
        buffer.insert(2, "\n")

        assertThat(state.inlayHints).isEmpty()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(-1L)
    }

    @Test
    fun currentResponseBeforeQueuedChanges_shouldNotBeRebasedTwice() {
        val tasks = ArrayDeque<Runnable>()
        val buffer = RopeTextBuffer("edit\ncall(1)", changeExecutor = Executor { tasks.addLast(it) })
        val state = EditorState(buffer)
        buffer.insert(2, "\n")
        buffer.insert(2, "\n")
        val currentHint = EditorInlayHint(3, 5, "value:")
        state.replaceInlayHintsInLines(0..3, listOf(currentHint), buffer.version)
        val layoutGeneration = state.inlayHintsVersion

        tasks.removeFirst().run()

        assertThat(state.inlayHints).containsExactly(currentHint)
        assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun freshEmptyResponse_shouldRemoveRetainedHintsOnlyInsideRequestedWindow() {
        val buffer = RopeTextBuffer("top\nedit\nbottom")
        val state = EditorState(buffer)
        val top = EditorInlayHint(0, 1, "top:")
        val bottom = EditorInlayHint(2, 1, "bottom:")
        state.replaceInlayHintsInLines(0..2, listOf(top, bottom), buffer.version)
        buffer.insert(buffer.positionToOffset(1, 2), "x")

        assertThat(state.replaceInlayHintsInLines(0..1, emptyList(), buffer.version)).isTrue()
        assertThat(state.inlayHints).containsExactly(bottom)
    }

    @Test
    fun explicitlyClearedHints_shouldStayClearedWhileTyping() {
        val buffer = RopeTextBuffer("call(1)\nbottom")
        val state = EditorState(buffer)
        state.replaceInlayHintsInLines(0..0, listOf(EditorInlayHint(0, 5, "value:")), buffer.version)
        state.clearInlayHints()
        val layoutGeneration = state.inlayHintsVersion

        buffer.insert(buffer.length, "x")

        assertThat(state.inlayHints).isEmpty()
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(-1L)
        assertThat(state.inlayHintsVersion).isEqualTo(layoutGeneration)
    }

    @Test
    fun replaceInlayHintsInLines_shouldMergeViewportAtCurrentVersion() {
        val buffer = RopeTextBuffer("call(1)\nvalue")
        val state = EditorState(buffer)
        val parameterHint = EditorInlayHint(
            line = 0,
            column = 5,
            label = "value:",
            kind = EditorInlayHintKind.PARAMETER,
            paddingRight = true,
        )
        val typeHint = EditorInlayHint(
            line = 1,
            column = 5,
            label = ": int",
            kind = EditorInlayHintKind.TYPE,
        )

        assertThat(state.replaceInlayHintsInLines(0..0, listOf(parameterHint), buffer.version)).isTrue()
        assertThat(state.replaceInlayHintsInLines(1..1, listOf(typeHint), buffer.version)).isTrue()

        assertThat(state.inlayHints).containsExactly(parameterHint, typeHint).inOrder()
        assertThat(state.inlayHintsByLine.keys).containsExactly(0, 1)
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }

    @Test
    fun replaceInlayHintsInLines_shouldRejectStaleVersion() {
        val buffer = RopeTextBuffer("value")
        val state = EditorState(buffer)
        buffer.insert(0, "x")

        val applied = state.replaceInlayHintsInLines(
            lines = 0..0,
            hints = listOf(EditorInlayHint(0, 1, ": int")),
            documentVersion = buffer.version - 1,
        )

        assertThat(applied).isFalse()
        assertThat(state.inlayHints).isEmpty()
    }

    @Test
    fun insertingAtParameterAnchor_shouldKeepHintBeforeArgument() {
        val buffer = RopeTextBuffer("call(1)")
        val state = EditorState(buffer)
        state.replaceInlayHintsInLines(
            lines = 0..0,
            hints = listOf(EditorInlayHint(0, 5, "value:", EditorInlayHintKind.PARAMETER)),
            documentVersion = buffer.version,
        )
        buffer.insert(5, "2")

        assertThat(state.inlayHints).containsExactly(EditorInlayHint(0, 5, "value:", EditorInlayHintKind.PARAMETER))
        assertThat(state.inlayHintsByLine.keys).containsExactly(0)
        assertThat(state.inlayHintsDocumentVersion).isEqualTo(buffer.version)
    }
}
