package org.futo.inputmethod.latin.uix.actions

import android.content.Intent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.ATLCompat
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.AUDIO_FOCUS
import org.futo.inputmethod.latin.uix.Action
import org.futo.inputmethod.latin.uix.ActionWindow
import org.futo.inputmethod.latin.uix.ActionBarHeight
import org.futo.inputmethod.latin.uix.ActionSep
import org.futo.inputmethod.latin.uix.VoiceEditor
import org.futo.inputmethod.latin.uix.actionBarColor
import org.futo.inputmethod.latin.uix.safeKeyboardPadding
import org.futo.inputmethod.latin.uix.CAN_EXPAND_SPACE
import org.futo.inputmethod.latin.uix.CloseResult
import org.futo.inputmethod.latin.uix.DISALLOW_SYMBOLS
import org.futo.inputmethod.latin.uix.EXPERIMENTAL_OPENCL
import org.futo.inputmethod.latin.uix.EXPERIMENTAL_OPENCL_FAST
import org.futo.inputmethod.latin.uix.ENABLE_SOUND
import org.futo.inputmethod.latin.uix.KeyboardManagerForAction
import org.futo.inputmethod.latin.uix.ModelSelection
import org.futo.inputmethod.latin.uix.PREFER_BLUETOOTH
import org.futo.inputmethod.latin.uix.PersistentActionState
import org.futo.inputmethod.latin.uix.SEGMENT_PREVIEW
import org.futo.inputmethod.latin.uix.USE_PERSONAL_DICT
import org.futo.inputmethod.latin.uix.USE_VAD_AUTOSTOP
import org.futo.inputmethod.latin.uix.VOICE_INPUT_THREADS
import org.futo.inputmethod.latin.uix.getSetting
import org.futo.inputmethod.latin.uix.setSetting
import org.futo.inputmethod.latin.uix.settings.SettingsActivity
import org.futo.inputmethod.latin.uix.VoiceTranscriptHistory
import org.futo.inputmethod.latin.uix.copyVoiceTranscript
import org.futo.voiceinput.shared.RecognitionEngine
import org.futo.inputmethod.latin.xlm.UserDictionaryObserver
import org.futo.voiceinput.shared.DictationTrigger
import org.futo.voiceinput.shared.ModelDoesNotExistException
import org.futo.voiceinput.shared.RecognizerView
import org.futo.voiceinput.shared.RecognizerViewListener
import org.futo.voiceinput.shared.RecognizerViewSettings
import org.futo.voiceinput.shared.RecordingSettings
import org.futo.voiceinput.shared.SoundPlayer
import org.futo.voiceinput.shared.sherpa.SherpaThreads
import org.futo.voiceinput.shared.types.MagnitudeState
import org.futo.voiceinput.shared.types.Language
import org.futo.voiceinput.shared.types.ModelLoader
import org.futo.voiceinput.shared.types.getLanguageFromWhisperString
import org.futo.voiceinput.shared.ui.MicrophoneDeviceState
import org.futo.voiceinput.shared.whisper.DecodingConfiguration
import org.futo.voiceinput.shared.whisper.ModelManager
import org.futo.voiceinput.shared.whisper.MultiModelRunConfiguration
import java.util.Locale

// Accepted transcripts reach storage in session completion order, even across keyboard windows.
private val historyWriter = Dispatchers.IO.limitedParallelism(1)

val SystemVoiceInputAction = Action(
    icon = R.drawable.mic_fill,
    name = R.string.action_system_voice_input_title,
    simplePressImpl = { it, _ ->
        it.triggerSystemVoiceInput()
    },
    persistentState = null,
    windowImpl = null,
    shownInEditor = false
)


class VoiceInputPersistentState(val manager: KeyboardManagerForAction) : PersistentActionState {
    val modelManager = ModelManager(manager.getContext())
    val soundPlayer: SoundPlayer? = if(ATLCompat.IsATL) null else SoundPlayer(manager.getContext())
    val userDictionaryObserver = UserDictionaryObserver(manager.getContext())

    override suspend fun cleanUp() {
        modelManager.cleanUp()
    }

    override fun close() {
        runBlocking { modelManager.cleanUp() }
        userDictionaryObserver.unregister()
    }
}

internal abstract class VoiceInputToolbarWindow(protected val editor: VoiceEditor) : ActionWindow() {
    fun isEditorFocused(): Boolean = editor.isFocused()

    fun isEditorSuspendedFor(editorInfo: EditorInfo?): Boolean = editor.isSuspendedFor(editorInfo)

    /** Message-only windows close when the keyboard hides; a dictation session continues. */
    open val survivesHide: Boolean get() = false

    /** Keyboard shown again in the originating editor after a transient hide. */
    open fun onEditorResumed() {}

    override fun close(): CloseResult {
        editor.close()
        return CloseResult.Default
    }

    final override val onlyShowAboveKeyboard = true

    @Composable
    final override fun WindowContents(keyboardShown: Boolean) = Toolbar()

    @Composable
    abstract fun Toolbar()

    open fun stopRecording() {}

    /** Called when the mic is held rather than tapped, before capture starts. */
    open fun setHoldToTalk() {}
}

private class VoiceInputActionWindow(
    val manager: KeyboardManagerForAction, val state: VoiceInputPersistentState,
    val model: ModelLoader, val locales: List<Locale>, val engine: RecognitionEngine,
    editor: VoiceEditor
) : VoiceInputToolbarWindow(editor), RecognizerViewListener {
    val context = manager.getContext()

    private var shouldPlaySounds: Boolean = false
    private fun loadSettings(): RecognizerViewSettings {
        val enableSound = context.getSetting(ENABLE_SOUND)
        val verboseFeedback = false//context.getSetting(VERBOSE_PROGRESS)
        val disallowSymbols = context.getSetting(DISALLOW_SYMBOLS)
        val useBluetoothAudio = context.getSetting(PREFER_BLUETOOTH)
        val requestAudioFocus = context.getSetting(AUDIO_FOCUS)
        val canExpandSpace = context.getSetting(CAN_EXPAND_SPACE)
        val stopOnSilence = context.getSetting(USE_VAD_AUTOSTOP)
        val usePersonalDict = context.getSetting(USE_PERSONAL_DICT)

        val primaryModel = model
        val languageSpecificModels = mutableMapOf<Language, ModelLoader>()
        val allowedLanguages = locales.mapNotNull { getLanguageFromWhisperString(it.language) }.toSet()
        val glossary = if(usePersonalDict) {
            state.userDictionaryObserver.getWords(locales).filter { it.shortcut.isNullOrEmpty() }.map { it.word }
        } else {
            emptyList()
        }

        shouldPlaySounds = enableSound

        return RecognizerViewSettings(
            personalDictionary = {
                if(context.getSetting(USE_PERSONAL_DICT)) {
                    state.userDictionaryObserver.getWords(locales)
                        .filter { it.shortcut.isNullOrEmpty() }.map { it.word }
                } else emptyList()
            },
            shouldShowInlinePartialResult = false,
            shouldShowVerboseFeedback = verboseFeedback,
            modelRunConfiguration = MultiModelRunConfiguration(
                primaryModel = primaryModel,
                languageSpecificModels = languageSpecificModels,
                experimentalOpenCl = context.getSetting(EXPERIMENTAL_OPENCL),
                fastDictation = context.getSetting(EXPERIMENTAL_OPENCL_FAST),
                engine = engine
            ),
            decodingConfiguration = DecodingConfiguration(
                glossary = glossary,
                languages = allowedLanguages,
                suppressSymbols = disallowSymbols
            ),
            recordingConfiguration = RecordingSettings(
                preferBluetoothMic = useBluetoothAudio,
                requestAudioFocus = requestAudioFocus,
                canExpandSpace = canExpandSpace,
                stopOnSilence = stopOnSilence,
                trigger = { dictationTrigger }
            ),
            segmentPreview = segmentPreview,
            sherpaThreads = SherpaThreads.fromPreference(context.getSetting(VOICE_INPUT_THREADS))
        )
    }

    private var recognizerView: MutableState<RecognizerView?> = mutableStateOf(null)
    private var modelException: MutableState<ModelDoesNotExistException?> = mutableStateOf(null)

    // Set by the host when the mic was held. Read by capture at start so a hold
    // session can never inherit tap-to-toggle's opt-in silence finalization.
    @Volatile private var dictationTrigger = DictationTrigger.TapToToggle

    // The opt-in is read once when the window opens, and its transaction is
    // bound to the focused editor at that moment. Later field changes close
    // this window, so no segment can migrate to a different editor.
    private val segmentPreview = context.getSetting(SEGMENT_PREVIEW)
    private var resultDelivery: VoiceResultDelivery? = null
    private var wasFinished = false
    private var closed = false
    // Final transcript that arrived while the keyboard was transiently hidden;
    // already in history, and delivered when the originating editor resumes.
    private var pendingFinalTranscript: String? = null
    // Only touched on historyWriter, which runs one write at a time.
    private var savedWhileHidden = false
    override val survivesHide: Boolean get() = true
    private var suspendedOutcome: Pair<TranscriptOutcome, String>? = null
    private var recovery by mutableStateOf<TranscriptOutcome?>(null)
    private var stopRequested = false
    private var recordingStarted by mutableStateOf(false)
    private var microphoneSwitchError by mutableStateOf(false)
    private var microphoneSwitchErrorJob: Job? = null

    private fun complete(transcript: String, inserted: Boolean) {
        resultDelivery = null
        wasFinished = true
        recognizerView.value?.closeCompleted()
        if (transcript.isBlank()) {
            manager.closeActionWindow()
            return
        }
        manager.getLifecycleScope().launch(start = CoroutineStart.UNDISPATCHED) {
            val outcome = withContext(historyWriter + NonCancellable) {
                TranscriptOutcome.record(transcript, inserted) {
                    savedWhileHidden || VoiceTranscriptHistory(context).add(it)
                }
            }
            if (closed) return@launch
            if (editor.isSuspended() && (outcome == TranscriptOutcome.OpenHistory ||
                    outcome is TranscriptOutcome.CopyTranscript)) {
                // Keyboard transiently hidden while history was written; offer
                // recovery when the originating editor resumes.
                suspendedOutcome = outcome to transcript
                return@launch
            }
            if (!editor.isFocused()) {
                manager.closeActionWindow()
                return@launch
            }
            showOutcome(outcome, transcript)
        }
    }

    private fun showOutcome(outcome: TranscriptOutcome, transcript: String) {
        when (outcome) {
            TranscriptOutcome.OpenHistory -> recovery = outcome
            is TranscriptOutcome.CopyTranscript -> {
                recovery = outcome
                Toast.makeText(context, R.string.voice_recovery_needed, Toast.LENGTH_LONG).show()
            }
            TranscriptOutcome.Inserted -> {
                manager.announce(transcript)
                manager.closeActionWindow()
            }
            TranscriptOutcome.InsertedWithoutHistory -> {
                Toast.makeText(context, R.string.voice_history_save_failed, Toast.LENGTH_SHORT).show()
                manager.closeActionWindow()
            }
        }
    }

    override fun onEditorResumed() {
        if (!editor.isFocused()) {
            // A pending transcript is already in history.
            manager.closeActionWindow()
            return
        }
        val pending = pendingFinalTranscript
        if (pending != null) {
            pendingFinalTranscript = null
            resultDelivery?.deliver(pending)
            return
        }
        val suspended = suspendedOutcome ?: return
        suspendedOutcome = null
        showOutcome(suspended.first, suspended.second)
    }

    private val initJob = manager.getLifecycleScope().launch(Dispatchers.Default) {
        yield()
        val settings = loadSettings()

        yield()
        val recognizerView = try {
            RecognizerView(
                context = manager.getContext(),
                listener = this@VoiceInputActionWindow,
                settings = settings,
                lifecycleScope = manager.getLifecycleScope(),
                modelManager = state.modelManager
            )
        } catch(e: ModelDoesNotExistException) {
            modelException.value = e
            return@launch
        }

        withContext(Dispatchers.Main) {
            if (!editor.isFocused() && !editor.isSuspended()) {
                manager.closeActionWindow()
                return@withContext
            }
            resultDelivery = VoiceResultDelivery(
                segmentPreview, recognizerView.supportsSegmentPreview, editor::isFocused,
                editor::insert, ::complete, editor::isSuspended
            )
            this@VoiceInputActionWindow.recognizerView.value = recognizerView
            recognizerView.reset(preserveFastResidency = true)
            recognizerView.start()
        }
    }

    @Composable
    override fun windowName() = stringResource(R.string.action_voice_input_title)

    override fun stopRecording() {
        stopRequested = true
        if (recordingStarted) recognizerView.value?.finish()
    }

    override fun setHoldToTalk() {
        dictationTrigger = DictationTrigger.HoldToTalk
    }

    @Composable
    override fun Toolbar() {
        val outcome = recovery
        if (outcome != null) {
            val text = (outcome as? TranscriptOutcome.CopyTranscript)?.text
            VoiceToolbarRow(manager::closeActionWindow, R.string.voice_recovery_dismiss) {
                if (text != null) {
                    Text(text, Modifier.weight(1f).horizontalScroll(rememberScrollState()), maxLines = 1)
                    TextButton(onClick = {
                        if (editor.isFocused()) {
                            if (copyVoiceTranscript(context, text)) manager.closeActionWindow()
                            else Toast.makeText(context, R.string.voice_transcript_history_copy_failed, Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(stringResource(android.R.string.copy)) }
                } else {
                    Text(stringResource(R.string.voice_delivery_incomplete), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = {
                        manager.closeActionWindow()
                        SettingsActivity.openToNavDest(context, "voiceTranscriptHistory")
                    }) { Text(stringResource(R.string.voice_open_history)) }
                }
            }
            return
        }
        val recognizer = recognizerView.value
        val view = recognizer?.currentView
        val device = recognizer?.microphone
        val recording = view == RecognizerView.CurrentView.InnerRecognize
        VoiceToolbarRow(onCancel = manager::closeActionWindow) {
            if (recording && device?.bluetoothAvailable == true) {
                val route = stringResource(
                    if (device.bluetoothActive) R.string.voice_toolbar_bluetooth_active
                    else R.string.voice_toolbar_phone_active
                )
                IconButton(
                    onClick = { device.setBluetooth(!device.bluetoothActive) },
                    modifier = Modifier.semantics { stateDescription = route }
                ) {
                    Icon(
                        painterResource(org.futo.voiceinput.shared.R.drawable.bluetooth),
                        contentDescription = stringResource(R.string.voice_toolbar_switch_microphone),
                        modifier = Modifier.size(18.dp),
                        tint = if (device.bluetoothActive) MaterialTheme.colorScheme.primary
                               else MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                Spacer(Modifier.size(48.dp, 1.dp))
            }

            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                when {
                    modelException.value != null || view == RecognizerView.CurrentView.ModelError ->
                        ToolbarMessage(R.string.voice_toolbar_model_error, ::openSettings)
                    view == RecognizerView.CurrentView.PermissionError ->
                        ToolbarMessage(R.string.voice_toolbar_mic_permission) { recognizer?.openMicrophoneSettings() }
                    view == RecognizerView.CurrentView.MicrophoneError ->
                        ToolbarMessage(R.string.voice_toolbar_mic_error)
                    recording && recognizer?.magnitudeStatus == MagnitudeState.MIC_MAY_BE_BLOCKED ->
                        ToolbarMessage(R.string.voice_toolbar_mic_blocked)
                    recording && microphoneSwitchError -> ToolbarMessage(R.string.voice_toolbar_switch_failed)
                    recording || recordingStarted -> VoiceWaveform(
                        level = recognizer?.level ?: 0f,
                        transcribing = !recording,
                        modifier = Modifier.height(28.dp)
                    )
                    else -> ToolbarMessage(org.futo.voiceinput.shared.R.string.initializing)
                }
            }

            if (recording) {
                val stopLabel = stringResource(R.string.voice_toolbar_stop)
                IconButton(onClick = ::stopRecording, modifier = Modifier.semantics {
                    contentDescription = stopLabel
                }) {
                    Box(
                        Modifier.size(14.dp)
                            .background(MaterialTheme.colorScheme.onSurface, RoundedCornerShape(2.dp))
                    )
                }
            } else if (recordingStarted) {
                Spacer(Modifier.size(48.dp, 1.dp))
            }
        }
    }

    override fun close(): CloseResult {
        closed = true
        pendingFinalTranscript = null
        suspendedOutcome = null
        recovery = null
        resultDelivery?.invalidate()
        resultDelivery = null
        editor.close()
        initJob.cancel()
        microphoneSwitchErrorJob?.cancel()
        if (!wasFinished) recognizerView.value?.cancel()
        state.modelManager.cancelAll(preserveFastResidency = wasFinished)
        return CloseResult.Default
    }

    private var cancelPlayed = false
    override fun cancelled() {
        resultDelivery?.invalidate()
        manager.getLifecycleScope().launch(Dispatchers.Main) {
            if (!wasFinished) {
                if (shouldPlaySounds && !cancelPlayed) {
                    state.soundPlayer?.playCancelSound()
                    cancelPlayed = true
                }
                editor.close()
            }
        }
    }

    override fun recordingStarted(device: MicrophoneDeviceState) {
        recordingStarted = true
        if (stopRequested) {
            recognizerView.value?.finish()
            return
        }
        if (shouldPlaySounds) {
            state.soundPlayer?.playStartSound()
        }

    }

    override fun microphoneChanged(device: MicrophoneDeviceState) {
        if (device.bluetoothAvailable) {
            manager.getLifecycleScope().launch {
                context.setSetting(PREFER_BLUETOOTH, device.bluetoothPreferredByUser)
            }
        }
    }

    override fun microphoneSwitchFailed() {
        manager.announce(context.getString(R.string.voice_toolbar_switch_failed))
        microphoneSwitchErrorJob?.cancel()
        microphoneSwitchError = true
        microphoneSwitchErrorJob = manager.getLifecycleScope().launch {
            delay(2000)
            microphoneSwitchError = false
        }
    }

    override fun finished(result: String) {
        if (closed) return
        if (editor.isSuspended()) {
            // Processing finished while the keyboard is transiently hidden: release
            // the microphone and audio focus, save now, and insert on resume.
            pendingFinalTranscript = result
            wasFinished = true
            recognizerView.value?.closeCompleted()
            // Undispatched so the write survives the service being destroyed right after.
            manager.getLifecycleScope().launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(historyWriter + NonCancellable) {
                    savedWhileHidden = VoiceTranscriptHistory(context).add(result)
                }
            }
            return
        }
        if (editor.isFocused()) resultDelivery?.deliver(result) else manager.closeActionWindow()
    }

    override fun partialResult(result: String) = Unit

    override fun recordingPreview(text: String) {
        resultDelivery?.preview(text)
    }

    override fun requestPermission(onGranted: () -> Unit, onRejected: () -> Unit): Boolean {
        return false
    }

    override fun openSettings() {
        SettingsActivity.openToNavDest(context, "modelPicker")
    }
}

@Composable
private fun VoiceToolbarRow(
    onCancel: () -> Unit,
    cancelLabel: Int = R.string.voice_toolbar_cancel,
    content: @Composable RowScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth().height(ActionBarHeight)) {
        ActionSep()
        Row(
            Modifier.fillMaxSize().background(actionBarColor()).safeKeyboardPadding(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            content()
            IconButton(onClick = onCancel) {
                Icon(
                    painterResource(R.drawable.close),
                    contentDescription = stringResource(cancelLabel),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun ToolbarMessage(label: Int, onClick: (() -> Unit)? = null) {
    Text(
        text = stringResource(label),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun VoiceWaveform(level: Float, transcribing: Boolean, modifier: Modifier) {
    val magnitude = animateFloatAsState(level.coerceIn(0f, 1f), label = "Microphone level")
    val loadingBlend = animateFloatAsState(
        targetValue = if (transcribing) 1f else 0f,
        animationSpec = tween(durationMillis = 380),
        label = "Transcription transition"
    )
    val phase = if (transcribing) {
        rememberInfiniteTransition(label = "Transcription").animateFloat(
            initialValue = 0f,
            targetValue = (2 * kotlin.math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(durationMillis = 1800, easing = LinearEasing)),
            label = "Wave phase"
        )
    } else null
    val progress = if (transcribing) {
        val label = stringResource(R.string.voice_toolbar_transcribing)
        Modifier.semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        }
    } else Modifier
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().then(progress)) {
        val barCount = 21
        val step = size.width / (barCount + 1)
        val center = (barCount - 1) / 2f
        val angle = phase?.value ?: 0f
        val blend = loadingBlend.value
        val liveLevel = magnitude.value
        repeat(barCount) { index ->
            val taper = 1f - 0.7f * kotlin.math.abs(index - center) / center
            val variation = 0.55f + 0.45f * ((index * 7 % 11) / 10f)
            // Keep the live waveform's silhouette as the bars swell together,
            // with a small delay across the row.
            val pulse = 0.48f - 0.29f * kotlin.math.cos(angle - index * 0.07f)
            val amplitude = liveLevel + (pulse - liveLevel) * blend
            val halfHeight = 1.dp.toPx() + amplitude * taper * variation * size.height * 0.42f
            val x = step * (index + 1)
            drawLine(color, Offset(x, size.height / 2 - halfHeight),
                Offset(x, size.height / 2 + halfHeight), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/** The first mic tap opens the same picker used by Voice Input settings. */
private class VoiceInputFirstRunWindow(
    private val manager: KeyboardManagerForAction, editor: VoiceEditor
) : VoiceInputToolbarWindow(editor) {
    @Composable
    override fun windowName() = stringResource(R.string.action_voice_input_title)

    @Composable
    override fun Toolbar() {
        VoiceToolbarRow(onCancel = manager::closeActionWindow) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                TextButton(onClick = {
                    manager.closeActionWindow()
                    SettingsActivity.openToNavDest(manager.getContext(), "modelPickerSetup")
                }) {
                    Text(stringResource(R.string.model_picker_choose))
                }
            }
        }
    }
}

private class VoiceInputMessageWindow(
    editor: VoiceEditor,
    private val onCancel: () -> Unit,
    private val message: Int,
    private val action: (() -> Unit)? = null
) : VoiceInputToolbarWindow(editor) {
    @Composable
    override fun windowName() = stringResource(R.string.action_voice_input_title)

    @Composable
    override fun Toolbar() {
        VoiceToolbarRow(onCancel) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                ToolbarMessage(message, action)
            }
        }
    }
}

val VoiceInputAction = Action(icon = R.drawable.mic_fill,
    name = R.string.action_voice_input_title,
    simplePressImpl = null,
    keepScreenAwake = true,
    persistentState = { VoiceInputPersistentState(it) },
    windowImpl = { manager, persistentState ->
        val locales = manager.getActiveLocales()
        val context = manager.getContext()

        val editor = manager.openVoiceEditor()
        if (!editor.isFocused()) {
            VoiceInputMessageWindow(editor, manager::closeActionWindow, R.string.voice_editor_unavailable)
        } else if (ModelSelection.needsFirstRun(context, locales.firstOrNull() ?: java.util.Locale.ROOT)) {
            VoiceInputFirstRunWindow(manager, editor)
        } else {
            val engine = ModelSelection.effectiveEngine(context)
            val model = ModelSelection.resolveModel(context, locales, engine)
            if(model == null) {
                VoiceInputMessageWindow(editor, manager::closeActionWindow, R.string.voice_toolbar_model_error) {
                    SettingsActivity.openToNavDest(context, "modelPicker")
                }
            } else {
                VoiceInputActionWindow(
                    manager = manager, state = persistentState as VoiceInputPersistentState,
                    locales = locales, model = model, engine = engine, editor = editor
                )
            }
        }
    }
)
