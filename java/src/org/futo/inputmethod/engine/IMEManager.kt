package org.futo.inputmethod.engine

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.inputmethod.annotations.UsedForTesting
import org.futo.inputmethod.engine.general.ActionInputTransactionIME
import org.futo.inputmethod.engine.general.GeneralIME
import org.futo.inputmethod.engine.general.ChineseIME
import org.futo.inputmethod.engine.general.JapaneseIME
import org.futo.inputmethod.event.Event
import org.futo.inputmethod.latin.LatinIME
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.settings.SettingsValues
import org.futo.inputmethod.latin.uix.ActionInputTransaction
import org.futo.inputmethod.latin.uix.VoiceEditor
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.actions.throwIfDebug
import org.futo.inputmethod.latin.uix.dataStore
import org.futo.inputmethod.latin.uix.deferSetSetting
import org.futo.inputmethod.latin.uix.getSetting
import org.futo.inputmethod.latin.uix.isDeviceLocked
import org.futo.inputmethod.latin.uix.isDirectBootUnlocked
import org.futo.inputmethod.latin.uix.utils.ModelOutputSanitizer
import org.futo.inputmethod.latin.uix.utils.TextContext
import org.futo.inputmethod.latin.utils.InputTypeUtils
import org.futo.inputmethod.v2keyboard.KeyboardLayoutSetV2

enum class IMEMessage {
    ReloadResources,
    ReloadPersonalDict,
}

val GlobalIMEMessage = MutableSharedFlow<IMEMessage>(
    replay = 0,
    extraBufferCapacity = 8
)

private val ImesEverUsedWithDictionaryPersonalization = SettingsKey(
    stringSetPreferencesKey("ImesEverUsedWithDictionaryPersonalization"),
    emptySet()
)

internal data class VoiceEditorIdentity(
    val packageName: String?,
    val fieldId: Int,
    val fieldName: String?,
    val inputType: Int
)

private fun EditorInfo.voiceIdentity() =
    VoiceEditorIdentity(packageName, fieldId, fieldName, inputType)

/**
 * Binding of one dictation session to its originating editor.
 *
 * A transient keyboard hide (input view hidden without finishing input, e.g.
 * back/swipe-down) suspends the binding instead of invalidating it: recording
 * may continue, but delivery is paused. Resuming requires the same editor
 * identity and the same [connection]: fields inside one WebView or Compose view
 * can share an identity. Anything else, a true input finish, or closing
 * permanently invalidates it so a transcript can never migrate to another field.
 */
internal class VoiceEditorBinding(
    val identity: VoiceEditorIdentity,
    private val connection: Any?,
    generation: Long
) {
    enum class State { Active, Suspended, Invalidated, Closed }

    var state = State.Active
        private set
    var generation = generation
        private set

    val isSuspended: Boolean get() = state == State.Suspended

    fun matches(candidate: VoiceEditorIdentity, connection: Any?): Boolean =
        candidate == identity && connection != null && connection === this.connection

    fun suspend() {
        if (state == State.Active) state = State.Suspended
    }

    /**
     * Attempt to resume a suspended binding at [generation]. Returns true only when
     * the candidate is the originating editor; any mismatch invalidates permanently.
     */
    fun resume(candidate: VoiceEditorIdentity?, connection: Any?, generation: Long): Boolean = when (state) {
        State.Suspended -> if (candidate != null && matches(candidate, connection)) {
            this.generation = generation
            state = State.Active
            true
        } else {
            state = State.Invalidated
            false
        }
        State.Active, State.Invalidated, State.Closed -> false
    }

    fun invalidate() {
        if (state != State.Closed) state = State.Invalidated
    }

    fun close() {
        state = State.Closed
    }
}

enum class IMEKind(val factory: (IMEHelper) -> IMEInterface) {
    General({ GeneralIME(it) }),
    Chinese({ ChineseIME(it) }),
    Japanese({ JapaneseIME(it) })
}

class IMEManager(
    private val service: LatinIME,
) {
    private val helper = IMEHelper(service)
    private val settings = Settings.getInstance()
    private val imes: MutableMap<IMEKind, IMEInterface> = mutableMapOf()
    private var activeIme by mutableStateOf<IMEInterface?>(null)

    @Composable fun isImeLoading(): Boolean = activeIme?.getLoadingState()?.value == true

    private fun getActiveIMEKind(settingsValues: SettingsValues): IMEKind =
        when(settingsValues.mLocale.language) {
            "zh" -> IMEKind.Chinese
            "ja" -> IMEKind.Japanese
            else -> IMEKind.General
        }

    private fun onImeChanged(old: IMEInterface?, new: IMEInterface) {
        if(old != null && inInput) {
            activeIme?.onFinishInput()
            startIme(new)
        }

        helper.setPreedit(null)

        service.latinIMELegacy.mKeyboardSwitcher?.mainKeyboardView?.setImeAllowsGestureInput(
            new.isGestureHandlingAvailable())
    }

    fun getActiveIME(
        settingsValues: SettingsValues,
    ): IMEInterface {
        currentActionInputTransactionIME?.let { return it }

        val kind = getActiveIMEKind(settingsValues)

        if(
            settingsValues.isPersonalizationEnabled
                && !service.getSetting(ImesEverUsedWithDictionaryPersonalization).contains(kind.name)
        ) {
            service.lifecycleScope.launch(Dispatchers.IO) {
                service.dataStore.edit {
                    it[ImesEverUsedWithDictionaryPersonalization.key] =
                        (it[ImesEverUsedWithDictionaryPersonalization.key] ?: emptySet()) +
                                setOf(kind.name)
                }
            }
        }

        return imes.getOrPut(kind) {
            kind.factory(helper).also {
                if(created) it.onCreate()
            }
        }.also {
            if(activeIme != it) {
                onImeChanged(activeIme, it)
            }
            activeIme = it
        }
    }

    private var created = false
    fun onCreate() {
        created = true
        imes.forEach { it.value.onCreate() }
    }

    fun onDestroy() {
        created = false
        imes.forEach { it.value.onDestroy() }
    }

    fun onDeviceUnlocked() {
        imes.forEach { it.value.onDeviceUnlocked() }
    }

    private var inInput = false
    private var inputViewGeneration = 0L
    fun onStartInput() {
        val ime = getActiveIME(settings.current)
        inInput = true
        startIme(ime)
        prevSelection = null
        resumeSuspendedVoiceEditor()
    }

    /** [transientHide]: finish typing as usual, but keep a voice session resumable. */
    @JvmOverloads fun onFinishInput(transientHide: Boolean = false) {
        inputViewGeneration++
        val ime = getActiveIME(settings.current)
        inInput = false
        ime.onFinishInput()

        currentActionInputTransactionIME?.let { endInputTransaction(it) }

        if (transientHide) suspendVoiceEditor() else invalidateVoiceEditor()
    }

    /** A true input finish (editor change, IME unbind) ends even a suspended binding. */
    fun invalidateVoiceEditor() {
        activeVoiceHandle?.binding?.invalidate()
        activeVoiceHandle = null
    }

    /** Transient keyboard hide: pause editor delivery, keep the session resumable. */
    fun suspendVoiceEditor() {
        activeVoiceHandle?.binding?.suspend()
    }

    private fun resumeSuspendedVoiceEditor() {
        val handle = activeVoiceHandle ?: return
        if (!handle.binding.isSuspended) return
        if (!handle.binding.resume(helper.getCurrentEditorInfo()?.voiceIdentity(),
                helper.getCurrentInputConnection(), inputViewGeneration)) activeVoiceHandle = null
    }

    fun clearUserHistoryDictionaries() {
        if(!created) {
            throwIfDebug(IllegalStateException("Cannot clear user history dictionaries before being created."))
            return
        }

        if(!helper.context.isDirectBootUnlocked) return

        val imesToClear = service.getSetting(ImesEverUsedWithDictionaryPersonalization)
        IMEKind.entries.forEach { kind ->
            if(imesToClear.contains(kind.name)) {
                imes.getOrPut(kind) {
                    kind.factory(helper).also {
                        if (created) it.onCreate()
                    }
                }.clearUserHistoryDictionaries()
            }
        }
        service.deferSetSetting(service, ImesEverUsedWithDictionaryPersonalization.key, emptySet())
    }

    private var currentActionInputTransactionIME: ActionInputTransactionIME? = null
    fun createInputTransaction(
        onTyping: (() -> Unit)? = null
    ): ActionInputTransaction {
        if(currentActionInputTransactionIME != null) {
            throwIfDebug(IllegalStateException("Cannot create an input transaction while one is already active."))
            endInputTransaction(currentActionInputTransactionIME!!)
        }
        if(!inInput) {
            throwIfDebug(IllegalStateException("Cannot create an input transaction while outside of input."))
        }

        val existingIme = getActiveIME(settings.current)
        val ime = ActionInputTransactionIME(helper, onTyping)
        currentActionInputTransactionIME = ime

        var selectionUpdated = false
        prevSelection?.apply {
            if(currHash() == hash) {
                ime.onUpdateSelection(
                    -1, -1,
                    newSelStart,
                    newSelEnd,
                    composingSpanStart,
                    composingSpanEnd
                )
                selectionUpdated = true
            }
        }

        if(!selectionUpdated) {
            ime.onUpdateSelection(
                -1, -1,
                helper.getCurrentEditorInfo()?.initialSelStart ?: -1,
                helper.getCurrentEditorInfo()?.initialSelEnd ?: -1,
                -1, -1
            )
        }

        existingIme.onFinishInput()

        return ime
    }

    private var activeVoiceHandle: VoiceEditorHandle? = null

    private inner class VoiceEditorHandle(
        val binding: VoiceEditorBinding,
        private val connection: InputConnection?,
        private val writable: Boolean
    ) : VoiceEditor {
        override fun isFocused(): Boolean {
            if (binding.state != VoiceEditorBinding.State.Active || !inInput ||
                binding.generation != inputViewGeneration || !writable ||
                helper.context.isDeviceLocked) return false
            val currentEditor = helper.getCurrentEditorInfo() ?: return false
            return binding.matches(currentEditor.voiceIdentity(), helper.getCurrentInputConnection())
        }

        override fun isSuspended(): Boolean = binding.isSuspended

        override fun isSuspendedFor(editorInfo: EditorInfo?): Boolean =
            binding.isSuspended && editorInfo != null &&
                binding.matches(editorInfo.voiceIdentity(), helper.getCurrentInputConnection())

        private fun readContext(connection: InputConnection) = TextContext(
            connection.getTextBeforeCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0),
            connection.getTextAfterCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0)
        )

        override fun insert(text: String): Boolean {
            if (connection == null || !isFocused() || currentActionInputTransactionIME != null) return false
            if (text.isBlank()) return true
            // Finish regular keyboard composition for this synchronous edit, then restore typing.
            return try {
                helper.requestCursorUpdate()
                if (!isFocused()) return false
                val transaction = createInputTransaction()
                try {
                    if (!isFocused()) return false
                    val formatted = ModelOutputSanitizer.sanitize(text, readContext(connection))
                    if (formatted.isBlank()) return true
                    // A buffering wrapper can report success before the editor receives the write.
                    isFocused() && connection.commitText(formatted, 1)
                } finally {
                    transaction.cancel()
                }
            } catch (_: RuntimeException) {
                // Remote reads during transaction creation can fail before commitText runs.
                false
            }
        }

        override fun close() {
            binding.close()
            if (activeVoiceHandle === this) activeVoiceHandle = null
        }
    }

    fun openVoiceEditor(): VoiceEditor {
        val editorInfo = helper.getCurrentEditorInfo()
        val inputType = editorInfo?.inputType ?: InputType.TYPE_NULL
        val writable = inInput && when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME ->
                !InputTypeUtils.isPasswordInputType(inputType) &&
                    !InputTypeUtils.isVisiblePasswordInputType(inputType)
            else -> false
        }

        activeVoiceHandle?.binding?.invalidate()
        val identity = VoiceEditorIdentity(
            editorInfo?.packageName, editorInfo?.fieldId ?: 0,
            editorInfo?.fieldName, inputType
        )
        val connection = helper.getCurrentInputConnection()
        return VoiceEditorHandle(
            VoiceEditorBinding(identity, connection, inputViewGeneration),
            connection,
            writable
        ).also { activeVoiceHandle = it }
    }

    private fun startIme(ime: IMEInterface) {
        ime.onStartInput()

        // We need to apply previous selection in the event of a switch, because IC.requestCursorUpdates isn't always reliable
        prevSelection?.apply {
            if(currHash() == hash) {
                ime.onUpdateSelection(
                    oldSelStart,
                    oldSelEnd,
                    newSelStart,
                    newSelEnd,
                    composingSpanStart,
                    composingSpanEnd
                )
            }
        }
    }

    fun endInputTransaction(inputTransactionIME: ActionInputTransactionIME) {
        if(inputTransactionIME == currentActionInputTransactionIME) {
            currentActionInputTransactionIME = null

            inputTransactionIME.ensureFinished()

            if (inInput) {
                val existingIme = getActiveIME(settings.current)
                startIme(existingIme)
            }
        }
    }

    data class Selection(
        val oldSelStart: Int,
        val oldSelEnd: Int,
        val newSelStart: Int,
        val newSelEnd: Int,
        val composingSpanStart: Int,
        val composingSpanEnd: Int,
        val hash: Int
    )

    private var prevSelection: Selection? = null

    private fun currHash(): Int {
        return (helper.getCurrentEditorInfo()?.hashCode() ?: 0) xor (helper.getCurrentInputConnection()?.hashCode() ?: 0)
    }

    private var pendingUpdateSelection: Pair<Job, Selection>? = null
    fun ensureUpdateSelectionFinished() {
        pendingUpdateSelection?.let {
            it.first.cancel()

            val s = it.second
            getActiveIME(settings.current).onUpdateSelection(
                s.oldSelStart, s.oldSelEnd,
                s.newSelStart, s.newSelEnd,
                s.composingSpanStart, s.composingSpanEnd
            )
        }
        pendingUpdateSelection = null
    }

    fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        composingSpanStart: Int,
        composingSpanEnd: Int
    ) {
        val sel = Selection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, composingSpanStart, composingSpanEnd, currHash())
        pendingUpdateSelection?.first?.cancel()
        pendingUpdateSelection = service.lifecycleScope.launch {
            delay(20L)
            withContext(Dispatchers.Main) {
                prevSelection = sel
                getActiveIME(settings.current).onUpdateSelection(
                    oldSelStart, oldSelEnd,
                    newSelStart, newSelEnd,
                    composingSpanStart, composingSpanEnd
                )
                pendingUpdateSelection = null
            }
        } to sel
    }

    fun setLayout(layout: KeyboardLayoutSetV2) {
        imes.values.forEach { it.onLayoutUpdated(layout) }
    }

    @UsedForTesting
    fun recycle() {
        imes.values.forEach { it.recycle() }
    }
}
