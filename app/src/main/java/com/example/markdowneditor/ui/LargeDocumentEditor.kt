package com.example.markdowneditor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.widget.EditText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.markdowneditor.R
import com.example.markdowneditor.data.TextCodec
import com.example.markdowneditor.editor.MarkdownStructure
import com.example.markdowneditor.editor.TextChange
import com.example.markdowneditor.model.EditorPreferences
import com.example.markdowneditor.preview.SOURCE_VIEWPORT_FRACTION
import kotlin.math.roundToInt

/**
 * Android's DynamicLayout reflows the affected paragraphs of an Editable. Keep the same
 * TextFieldState for commands, undo, drafts and save, and never reset the IME on ordinary input.
 * The platform's second undo stack and view-state text serialization are disabled in XML.
 */
internal class LargeDocumentView(context: Context, attrs: AttributeSet) : EditText(context, attrs) {
    private var editor: TextFieldState? = null
    private var source = ""
    private var syncing = false
    private var inputInProgress = false
    private var wrap = true
    private var accent: Int? = null
    var onViewportChanged: ((Int) -> Unit)? = null

    init {
        isSaveFromParentEnabled = false
        filters = arrayOf(InputFilter { input, start, end, _, _, _ ->
            if (!syncing) {
                for (i in start until end) {
                    if (input[i] == '\r') {
                        return@InputFilter TextCodec.normalizeLineEndings(input.subSequence(start, end).toString())
                    }
                }
            }
            null
        })
        addTextChangedListener(object : TextWatcher {
            private var from = 0
            private var removed = 0
            private var inserted = 0

            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                if (!syncing) inputInProgress = true
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (syncing) return
                from = start
                removed = before
                inserted = count
            }

            override fun afterTextChanged(s: Editable) {
                if (syncing) return
                try {
                    val model = editor ?: return
                    if (model.text.toString() != source) {
                        // An undo or toolbar edit was dispatched before the next view update.
                        syncSource(model)
                        return
                    }
                    val end = from + inserted
                    val lineEdit = if (removed == 0 && inserted == 1 && s[from] == '\n') {
                        MarkdownStructure.onEnter(source, from)
                    } else null
                    val start = lineEdit?.start ?: from
                    val replacement = lineEdit?.insert ?: s.subSequence(from, end).toString()
                    if (lineEdit != null) {
                        syncing = true
                        s.replace(start, end, replacement)
                        setSelection(start + replacement.length)
                    }
                    val caret = currentRange() ?: TextRange(start + replacement.length)
                    model.edit {
                        replace(start, from + removed, replacement)
                        selection = caret
                    }
                    source = model.text.toString()
                } finally {
                    syncing = false
                    inputInProgress = false
                }
            }
        })
    }

    private fun currentRange(): TextRange? {
        val start = selectionStart
        val end = selectionEnd
        return if (start < 0 || end < 0) null else TextRange(start, end)
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        val model = editor ?: return
        if (syncing || inputInProgress || selStart < 0 || selEnd < 0) return
        val range = TextRange(selStart, selEnd)
        if (model.selection != range && model.text.toString() == source) {
            model.edit { selection = range }
        }
    }

    fun bind(
        model: TextFieldState,
        readOnly: Boolean,
        wordWrap: Boolean,
        fontPx: Float,
        linePx: Int,
        foreground: Int,
        primary: Int,
        highlight: Int,
    ) {
        if (isEnabled == readOnly) isEnabled = !readOnly
        if (textSize != fontPx) setTextSize(TypedValue.COMPLEX_UNIT_PX, fontPx)
        if (lineHeight != linePx) setLineHeight(linePx)
        if (wrap != wordWrap) {
            wrap = wordWrap
            setHorizontallyScrolling(!wrap)
        }
        if (currentTextColor != foreground) setTextColor(foreground)
        if (accent != primary) {
            accent = primary
            highlightColor = highlight
            textCursorDrawable = textCursorDrawable?.mutate()?.apply { setTint(primary) }
        }
        syncSource(model)
    }

    private fun syncSource(model: TextFieldState) {
        syncing = true
        try {
            val next = model.text.toString()
            val selection = model.selection
            if (editor !== model) {
                editor = model
                setText(next, BufferType.EDITABLE)
            } else if (next != source) {
                val change = TextChange.between(source, next)
                editableText.replace(change.start, change.oldEnd, next, change.start, change.newEnd)
            }
            source = next
            if (currentRange() != selection) setSelection(selection.start, selection.end)
        } finally {
            syncing = false
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        reportViewport()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        reportViewport()
    }

    fun reportViewport() {
        val notify = onViewportChanged ?: return
        val lines = layout ?: return
        val offset = when {
            scrollY <= 0 -> 0
            !canScrollVertically(1) -> length()
            else -> lines.getLineStart(lines.getLineForVertical(
                scrollY + (height * SOURCE_VIEWPORT_FRACTION).roundToInt(),
            ))
        }
        notify(offset)
    }

    fun reveal(offset: Int, jump: Boolean) {
        if (jump) requestFocus()
        post {
            if (!isAttachedToWindow || offset !in 0..length()) return@post
            val lines = layout ?: return@post
            val line = lines.getLineForOffset(offset)
            val top = lines.getLineTop(line)
            if (jump || top < scrollY || lines.getLineBottom(line) > scrollY + height) {
                val target = top - (height * SOURCE_VIEWPORT_FRACTION).roundToInt()
                scrollTo(scrollX, target.coerceIn(0, (lines.height - height).coerceAtLeast(0)))
            }
            bringPointIntoView(offset)
        }
    }
}

// AndroidView supplies Compose constraints and has no XML parent during factory inflation.
@SuppressLint("InflateParams")
@Composable
internal fun LargeDocumentEditor(
    editor: TextFieldState,
    preferences: EditorPreferences,
    readOnly: Boolean,
    transferFocus: Boolean,
    pendingOffset: Int?,
    searchMatch: TextRange?,
    onJumpHandled: () -> Unit,
    onViewport: ((Int) -> Unit)?,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val fontPx = with(LocalDensity.current) { preferences.fontSizeSp.sp.toPx() }
    var view by remember { mutableStateOf<LargeDocumentView?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            (LayoutInflater.from(context).inflate(R.layout.large_document_editor, null)
                as LargeDocumentView).also {
                view = it
                if (transferFocus) it.post { it.requestFocus() }
            }
        },
        update = {
            it.onViewportChanged = onViewport
            it.bind(
                editor, readOnly, preferences.wordWrap, fontPx, (fontPx * 1.7f).roundToInt(),
                colors.onSurface.toArgb(), colors.primary.toArgb(), colors.primary.copy(alpha = .24f).toArgb(),
            )
        },
    )
    LaunchedEffect(view, preferences.wordWrap) {
        val position = editor.selection.end
        if (position > 0 && searchMatch == null && pendingOffset == null) {
            view?.reveal(position, jump = false)
        }
    }
    LaunchedEffect(view, onViewport != null) { view?.reportViewport() }
    LaunchedEffect(view, pendingOffset, searchMatch) {
        val target = view ?: return@LaunchedEffect
        val offset = pendingOffset ?: searchMatch?.start ?: return@LaunchedEffect
        target.reveal(offset, pendingOffset != null)
        if (pendingOffset != null) onJumpHandled()
    }
}
