package com.bossleader.python.editor

import android.content.Context
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.TextAttribute
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor

internal class EditorBuffer(
    context: Context,
    initialPath: String,
    value: String,
    font: Typeface,
    fontSize: Int,
    customShortcut: (Char) -> Boolean,
    private val changed: (EditorBuffer) -> Unit
) {
    var path by mutableStateOf(initialPath)
        private set
    var dirty by mutableStateOf(false)
        private set
    var generation = 0
        private set
    var searchRevision by mutableIntStateOf(0)
        private set

    val view = IdeEditor(context, customShortcut).apply {
        setTypefaceText(font)
        setTypefaceLineNumber(font)
        setTextSize(fontSize.toFloat())
        setLineSpacing(4f * resources.displayMetrics.density, 1f)
        setLineNumberEnabled(true)
        setBlockLineEnabled(true)
        setHighlightCurrentLine(true)
        setHighlightBracketPair(true)
        setWordwrap(false)
        setText(value)
        LanguageServices.apply(this, SourceLanguage.forFile(initialPath))
        subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
            generation++
            dirty = true
            changed(this@EditorBuffer)
        }
        subscribeEvent(PublishSearchResultEvent::class.java) { _, _ -> searchRevision++ }
        subscribeEvent(SelectionChangeEvent::class.java) { _, _ ->
            if (searcher.hasQuery()) searchRevision++
        }
    }

    fun move(destination: String) {
        val previous = SourceLanguage.forFile(path)
        path = destination
        val next = SourceLanguage.forFile(path)
        if (previous != next) LanguageServices.apply(view, next)
    }

    fun markSaved(version: Int) {
        if (generation == version) dirty = false
    }
}

internal class IdeEditor(context: Context, private val shortcut: (Char) -> Boolean) : CodeEditor(context) {
    var virtualCtrl by mutableStateOf(false)
    private var consumedSoftKey: Char? = null

    private fun control(character: Char): Boolean {
        virtualCtrl = false
        return when (character.lowercaseChar()) {
            'a' -> { selectAll(); true }
            'c' -> { copyText(false); true }
            'x' -> { if (cursor.isSelected) cutText(); true }
            'v' -> { pasteText(); true }
            'z' -> { undo(); true }
            'y' -> { redo(); true }
            else -> shortcut(character.lowercaseChar())
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if ((event.isCtrlPressed || virtualCtrl) && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            val character = 'a' + keyCode - KeyEvent.KEYCODE_A
            if (!(character == 'z' && event.isShiftPressed) && control(character)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val original = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(original, false) {
            private fun handleComposition(text: CharSequence?): Boolean {
                val key = text?.singleOrNull()
                if (virtualCtrl && key != null && control(key)) {
                    consumedSoftKey = key
                    return true
                }
                if (consumedSoftKey == key && key != null) return true
                consumedSoftKey = null
                return false
            }

            private fun handleCommit(text: CharSequence?): Boolean {
                val key = text?.singleOrNull()
                val consumed = key != null && consumedSoftKey == key
                consumedSoftKey = null
                return consumed || virtualCtrl && key != null && control(key)
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
                handleComposition(text) || super.setComposingText(text, newCursorPosition)

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
                handleCommit(text) || super.commitText(text, newCursorPosition)

            @RequiresApi(33)
            override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
                handleComposition(text) || super.setComposingText(text, newCursorPosition, textAttribute)

            @RequiresApi(33)
            override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
                handleCommit(text) || super.commitText(text, newCursorPosition, textAttribute)

            override fun finishComposingText(): Boolean {
                consumedSoftKey = null
                return super.finishComposingText()
            }
        }
    }
}
