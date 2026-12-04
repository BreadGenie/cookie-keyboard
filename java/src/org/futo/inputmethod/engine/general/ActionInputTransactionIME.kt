package org.futo.inputmethod.engine.general

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.futo.inputmethod.engine.IMEHelper
import org.futo.inputmethod.engine.IMEInterface
import org.futo.inputmethod.event.Event
import org.futo.inputmethod.latin.InputConnectionInternalComposingWrapper
import org.futo.inputmethod.latin.SupportsNonComposing
import org.futo.inputmethod.latin.VoiceInputAlternativeIC
import org.futo.inputmethod.latin.VoiceInputAlternativeICComposing
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.common.InputPointers
import org.futo.inputmethod.latin.uix.ActionInputTransaction
import org.futo.inputmethod.latin.uix.getSetting
import org.futo.inputmethod.latin.uix.utils.TextContext
import org.futo.inputmethod.latin.uix.utils.ModelOutputSanitizer
import org.futo.inputmethod.v2keyboard.KeyboardLayoutSetV2

class ActionInputTransactionIME(
    val helper: IMEHelper,
    private val onTyping: (() -> Unit)? = null,
    /** Segment preview keeps the mic open while the user types normally. */
    private val segmentMode: Boolean = false
) : IMEInterface, ActionInputTransaction {
    private val originalConnection = helper.getCurrentInputConnection()
    private var selectionStart = -1
    private var selectionEnd = -1
    private var previewStart = -1
    private var previewText: String? = null
    private var confirmedComposingRegion = false
    private var previewDetached = false
    val useComposingMode = run {
        val inputType = helper.getCurrentEditorInfo()?.inputType ?: 0
        val inputClass = inputType and EditorInfo.TYPE_MASK_CLASS
        inputClass == EditorInfo.TYPE_CLASS_TEXT
    }

    val ic = if(helper.context.getSetting(VoiceInputAlternativeIC) && SupportsNonComposing && useComposingMode) {
        InputConnectionInternalComposingWrapper(
            helper.context.getSetting(VoiceInputAlternativeICComposing),
            true,
            originalConnection,
            logText = false
        )
    } else {
        originalConnection
    }

    override fun onCreate() {}
    override fun onDestroy() {}
    override fun onDeviceUnlocked() {}
    override fun onStartInput() {}
    override fun onOrientationChanged() {}
    override fun onFinishInput() {}
    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        composingSpanStart: Int,
        composingSpanEnd: Int
    ) {
        selectionStart = newSelStart
        selectionEnd = newSelEnd
        previewText?.let { preview ->
            if (previewStart >= 0 && composingSpanStart == previewStart &&
                composingSpanEnd == previewStart + preview.length) {
                confirmedComposingRegion = true
            } else if (confirmedComposingRegion && composingSpanStart < 0) {
                previewDetached = true
            }
        }
        if(ic is InputConnectionInternalComposingWrapper) {
            if(!ic.mightBeBelated(oldSelStart, oldSelEnd, newSelStart, newSelEnd)) {
                ic.cursorUpdated(oldSelStart, oldSelEnd, newSelStart, newSelEnd)
            }
        }
    }

    override fun isGestureHandlingAvailable(): Boolean = false
    override fun onEvent(event: Event) {
        onTyping?.invoke() ?: return
        helper.replayInputEvent(event, this)
    }
    override fun onStartBatchInput() {}
    override fun onUpdateBatchInput(batchPointers: InputPointers?) {}
    override fun onEndBatchInput(batchPointers: InputPointers?) {}
    override fun onCancelBatchInput() {}
    override fun onCancelInput() {}
    override fun onFinishSlidingInput() {}
    override fun onCustomRequest(requestCode: Int): Boolean = false
    override fun onMovePointer(steps: Int, stepOverWords: Boolean, select: Boolean?) {}
    override fun onMoveDeletePointer(steps: Int) {}
    override fun onUpWithDeletePointerActive() {}
    override fun onUpWithPointerActive() {}
    override fun onSwipeLanguage(direction: Int) {}
    override fun onMovingCursorLockEvent(canMoveCursor: Boolean) {}
    override fun clearUserHistoryDictionaries() {}
    override fun requestSuggestionRefresh() {}
    override fun onLayoutUpdated(layout: KeyboardLayoutSetV2) { }

    override val textContext: TextContext = TextContext(
        beforeCursor = ic?.getTextBeforeCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0),
        afterCursor = ic?.getTextAfterCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0)
    )

    private val textTransaction = ActionTextTransaction(
        prepare = { helper.requestCursorUpdate() },
        writePartial = { text ->
            if (onTyping == null || ownsPreview()) {
                if (previewText == null) previewStart = selectionStart
                if (ic?.setComposingText(text, 1) == true && onTyping != null) {
                    previewText = text
                }
                (ic as? InputConnectionInternalComposingWrapper)?.send()
            }
        },
        writeFinal = { text ->
            if (onTyping == null || ownsPreview()) ic?.commitText(text, 1)
        },
        finish = {
            helper.endInputTransaction(this)
            (ic as? InputConnectionInternalComposingWrapper)?.send()
        },
        discardPartial = onTyping?.let {
            {
                helper.requestCursorUpdate()
                if (previewText != null && ownsPreview()) ic?.commitText("", 1)
            }
        }
    )

    private fun ownsPreview(): Boolean {
        if (originalConnection == null || helper.getCurrentInputConnection() !== originalConnection) return false
        val preview = previewText ?: return true
        return !previewDetached && originalConnection.getTextBeforeCursor(preview.length, 0)?.toString() == preview
    }

    override fun updatePartial(text: String) {
        if (!useComposingMode) return
        if (onTyping != null && previewText == null) {
            val variation = (helper.getCurrentEditorInfo()?.inputType ?: 0) and InputType.TYPE_MASK_VARIATION
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) return
            helper.requestCursorUpdate()
            // Replacing a selection is reserved for final delivery.
            if (selectionStart != selectionEnd || !originalConnection?.getSelectedText(0).isNullOrEmpty()) return
        }
        textTransaction.updatePartial(text)
    }

    override fun commit(text: String) = textTransaction.commit(text)
    override fun cancel() = textTransaction.cancel()
    fun ensureFinished() = textTransaction.invalidate()

    override fun isFocused(): Boolean =
        originalConnection != null && helper.getCurrentInputConnection() === originalConnection

    private fun canWriteSegment(): Boolean {
        if (!segmentMode || !useComposingMode || !isFocused()) return false
        val variation = (helper.getCurrentEditorInfo()?.inputType ?: 0) and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    }

    override fun commitSegment(text: String): Boolean {
        if (!canWriteSegment()) return false
        helper.requestCursorUpdate()
        val context = TextContext(
            originalConnection?.getTextBeforeCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0),
            originalConnection?.getTextAfterCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0)
        )
        val formatted = ModelOutputSanitizer.sanitize(text, context)
        if (formatted.isBlank()) return true
        val written = ic?.commitText(formatted, 1) == true
        (ic as? InputConnectionInternalComposingWrapper)?.send()
        return written
    }

    override fun finishSegments() {
        if (segmentMode) helper.endInputTransaction(this)
    }
}
