package org.futo.voiceinput.shared

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.SensorPrivacyManager
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.LifecycleCoroutineScope
import com.konovalov.vad.Vad
import com.konovalov.vad.config.FrameSize
import com.konovalov.vad.config.Mode
import com.konovalov.vad.config.Model
import com.konovalov.vad.config.SampleRate
import com.konovalov.vad.models.VadModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.futo.voiceinput.shared.ggml.InferenceCancelledException
import org.futo.voiceinput.shared.ggml.InvalidModelException
import org.futo.voiceinput.shared.types.AudioRecognizerListener
import org.futo.voiceinput.shared.types.InferenceState
import org.futo.voiceinput.shared.types.Language
import org.futo.voiceinput.shared.types.MagnitudeState
import org.futo.voiceinput.shared.types.ModelInferenceCallback
import org.futo.voiceinput.shared.types.ModelLoader
import org.futo.voiceinput.shared.ui.MicrophoneDeviceState
import org.futo.voiceinput.shared.whisper.DecodingConfiguration
import org.futo.voiceinput.shared.whisper.ModelManager
import org.futo.voiceinput.shared.whisper.MultiModelRunConfiguration
import org.futo.voiceinput.shared.whisper.MultiModelRunner
import org.futo.voiceinput.shared.whisper.isBlankResult
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

private fun getRecordingDeviceKind(type: Int): String {
    return when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "BUILTIN"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_TELEPHONY -> "TELEPHONY"
        AudioDeviceInfo.TYPE_DOCK -> "DOCK"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB_ACCESSORY"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DEVICE"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
        AudioDeviceInfo.TYPE_FM_TUNER -> "FM_TUNER"
        AudioDeviceInfo.TYPE_TV_TUNER -> "TV_TUNER"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "LINE_ANALOG"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "LINE_DIGITAL"
        AudioDeviceInfo.TYPE_IP -> "IP"
        AudioDeviceInfo.TYPE_BUS -> "BUS"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "REMOTE_SUBMIX"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE_HEADSET"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI_ARC"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI_EARC"
        AudioDeviceInfo.TYPE_DOCK_ANALOG -> "DOCK_ANALOG"
        else -> "unknown@${type}"
    }
}

/** How the user started the session. Gestures share capture but not every lifecycle rule. */
enum class DictationTrigger { TapToToggle, HoldToTalk }

/**
 * Opt-in stop-on-silence. Only tap-to-toggle may finalize after 15 continuous
 * seconds of silence; hold-to-talk always ends on pointer release instead.
 */
object SilenceStopPolicy {
    const val VAD_FRAME_MS = 30L
    const val SILENCE_MS = 15_000L
    const val REQUIRED_SILENT_FRAMES = (SILENCE_MS / VAD_FRAME_MS).toInt()

    fun shouldFinalize(
        enabled: Boolean,
        trigger: DictationTrigger,
        consecutiveSilentFrames: Int
    ): Boolean = enabled &&
        trigger == DictationTrigger.TapToToggle &&
        consecutiveSilentFrames >= REQUIRED_SILENT_FRAMES
}

data class RecordingSettings(
    val preferBluetoothMic: Boolean,
    val requestAudioFocus: Boolean,
    val canExpandSpace: Boolean,
    val stopOnSilence: Boolean,
    /** Read when capture starts, after the host has committed to a gesture. */
    val trigger: () -> DictationTrigger = { DictationTrigger.TapToToggle }
)

data class AudioRecognizerSettings(
    val modelRunConfiguration: MultiModelRunConfiguration,
    val decodingConfiguration: DecodingConfiguration,
    val recordingConfiguration: RecordingSettings,
    val personalDictionary: (() -> List<String>)? = null,
    /** Shared, off-by-default opt-in. Only an engine with segment capability emits. */
    val segmentPreview: Boolean = SegmentPreviewSetting.DEFAULT_ENABLED,
    /** CPU threads for Parakeet and Cohere Transcribe. */
    val sherpaThreads: Int = org.futo.voiceinput.shared.sherpa.SherpaThreads.DEFAULT
)

class ModelDoesNotExistException(val models: List<ModelLoader>) : Throwable()

class AudioRecognizer(
    private val context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    modelManager: ModelManager,
    private val listener: AudioRecognizerListener,
    private val settings: AudioRecognizerSettings
) {
    @Volatile private var isRecording = false
    private var recorder: AudioRecord? = null

    private val recognizer = createFinalRecognizer(settings.modelRunConfiguration.engine,
        sherpa = { org.futo.voiceinput.shared.provisioning.ProvisionedSherpaRecognizer.parakeet(context, settings.sherpaThreads) { (settings.personalDictionary?.invoke() ?: settings.decodingConfiguration.glossary).toList() } },
        cohere = { org.futo.voiceinput.shared.provisioning.ProvisionedSherpaRecognizer.cohere(context, settings.sherpaThreads) }) {
        WhisperFinalRecognizer(MultiModelRunner(modelManager), settings.modelRunConfiguration,
            settings.decodingConfiguration)
    }

    private val streaming get() = recognizer as? StreamingFinalRecognizer
    val supportsSegmentPreview: Boolean
        get() = recognizer.segmentPreviewCapability() == SegmentPreviewCapability.Available

    private var streamedSamples = 0
    private fun capturedSamples() = if(streaming != null) streamedSamples else floatSamples.position()
    private fun capture(samples: ShortArray, count: Int) {
        val pcm = FloatArray(count) { samples[it].toFloat() / Short.MAX_VALUE.toFloat() }
        val target = streaming
        if(target == null) floatSamples.put(pcm)
        else try { target.feed(pcm); streamedSamples += count } finally { pcm.fill(0f) }
    }

    private val canExpandSpace = settings.recordingConfiguration.canExpandSpace
    private val stopOnSilence = settings.recordingConfiguration.stopOnSilence

    private var floatSamples: FloatBuffer = FloatBuffer.allocate(16000 * 30)
    private var recorderJob: Job? = null
    private var modelJob: Job? = null
    private var loadModelJob: Job? = null

    private var focusRequest: AudioFocusRequest? = null

    private fun focusAudio() {
        unfocusAudio()

        if(!settings.recordingConfiguration.requestAudioFocus) return

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                focusRequest =
                    AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                        .build()
                audioManager.requestAudioFocus(focusRequest!!)
            }
        }catch(e: Exception) {
            e.printStackTrace()
        }
    }

    private fun unfocusAudio() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (focusRequest != null) {
                    audioManager.abandonAudioFocusRequest(focusRequest!!)
                }
                focusRequest = null
            }
        }catch(e: Exception) {
            e.printStackTrace()
        }
    }

    private val audioManager get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var microphoneState: MicrophoneDeviceState? = null
    private data class MicrophoneSwitch(val bluetooth: Boolean, val deadline: Long)
    private var microphoneSwitch: MicrophoneSwitch? = null

    private fun AudioDeviceInfo.isBluetoothMicrophone(): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET

    private fun bluetoothCommunicationDevice(): AudioDeviceInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices.firstOrNull { it.isBluetoothMicrophone() }
        } else null

    private fun bluetoothInputAvailable(): Boolean =
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).any { it.isBluetoothMicrophone() } ||
            bluetoothCommunicationDevice() != null

    private fun selectMicrophone(recorder: AudioRecord, bluetooth: Boolean): Boolean {
        val input = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            if (bluetooth) it.isBluetoothMicrophone() else it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
        }
        val communicationDevice = if (bluetooth) bluetoothCommunicationDevice() else null
        if (input == null && communicationDevice == null) return false

        val inputSelected = recorder.setPreferredDevice(input)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && communicationDevice != null) {
            val communicationSelected = audioManager.setCommunicationDevice(communicationDevice)
            return communicationSelected || (inputSelected && input != null)
        }
        if (!bluetooth && inputSelected) clearCommunicationDevice()
        return inputSelected
    }

    private fun microphoneState(recorder: AudioRecord): MicrophoneDeviceState {
        val route = recorder.routedDevice
        val previous = microphoneState
        val bluetoothActive = route?.isBluetoothMicrophone() == true
        val bluetoothAvailable = bluetoothActive || bluetoothInputAvailable()
        var preference = previous?.bluetoothPreferredByUser ?: settings.recordingConfiguration.preferBluetoothMic
        microphoneSwitch?.let { request ->
            val confirmed = if (request.bluetooth) bluetoothActive
                else route?.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
            if (confirmed) {
                preference = request.bluetooth
                microphoneSwitch = null
            } else if (android.os.SystemClock.elapsedRealtime() >= request.deadline) {
                microphoneSwitch = null
                listener.microphoneSwitchFailed()
            }
        }
        val name = route?.productName?.toString().orEmpty()

        if (previous != null && previous.bluetoothAvailable == bluetoothAvailable &&
            previous.bluetoothActive == bluetoothActive && previous.deviceName == name &&
            previous.bluetoothPreferredByUser == preference
        ) return previous

        return MicrophoneDeviceState(
            bluetoothAvailable = bluetoothAvailable,
            bluetoothActive = bluetoothActive,
            bluetoothPreferredByUser = preference,
            deviceName = name,
            setBluetooth = { bluetooth ->
                if (isRecording && this.recorder === recorder) {
                    microphoneSwitch = if (selectMicrophone(recorder, bluetooth)) {
                        MicrophoneSwitch(bluetooth, android.os.SystemClock.elapsedRealtime() + 2500)
                    } else {
                        listener.microphoneSwitchFailed()
                        null
                    }
                }
            }
        )
    }

    private fun clearCommunicationDevice() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        }
    }

    @Throws(ModelDoesNotExistException::class)
    private fun verifyModelsExist() {
        if (settings.modelRunConfiguration.engine != RecognitionEngine.Whisper) return
        val modelsThatDoNotExist = mutableListOf<ModelLoader>()

        if (!settings.modelRunConfiguration.primaryModel.exists(context)) {
            modelsThatDoNotExist.add(settings.modelRunConfiguration.primaryModel)
        }

        for (model in settings.modelRunConfiguration.languageSpecificModels.values) {
            if (!model.exists(context)) {
                modelsThatDoNotExist.add(model)
            }
        }

        if (modelsThatDoNotExist.isNotEmpty()) {
            throw ModelDoesNotExistException(modelsThatDoNotExist)
        }
    }

    init {
        verifyModelsExist()
    }

    private var diagnosticAdmission: Any? = null
    // Reset and cancel invalidate all queued terminal reports for the old recording.
    private val sessions = RecordingSessionGuard()
    /** Reports a terminal failure only while its recording session is still the current one. */
    private suspend fun reportFailure(epoch: Long) {
        sessions.report(epoch) {
            reset()
            listener.modelLoadingFailed()
        }
    }
    private fun releaseAdmission() {
        val token = diagnosticAdmission ?: return
        diagnosticAdmission = null
        // Job completion waits for blocking native work, even when its coroutine was cancelled.
        val pending = listOfNotNull(recorderJob, modelJob, loadModelJob).filter { !it.isCompleted }
        val remaining = java.util.concurrent.atomic.AtomicInteger(pending.size + 1)
        fun done() { if (remaining.decrementAndGet() == 0) org.futo.voiceinput.shared.opencl.VoiceWorkGate.release(token) }
        pending.forEach { it.invokeOnCompletion { done() } }
        done()
    }
    fun reset(preserveFastResidency: Boolean = false) {
        sessions.begin()
        recorderJob?.cancel()
        recorder?.let {
            if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
        }

        recorder?.release()
        recorder = null
        microphoneState = null
        microphoneSwitch = null

        modelJob?.cancel()
        loadModelJob?.cancel()
        isRecording = false

        recognizer.cancel(preserveFastResidency)
        releaseAdmission()

        unfocusAudio()

        clearCommunicationDevice()
    }

    fun finish() {
        if(!isRecording) return
        onFinishRecording()
    }

    fun cancel() {
        reset()
        listener.cancelled()
    }

    fun openPermissionSettings() {
        val packageName = context.packageName
        val micPermissionRequester = Intent()
        micPermissionRequester.setClassName(context, "org.futo.inputmethod.latin.MicPermissionActivity")
        micPermissionRequester.setFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        context.startActivity(micPermissionRequester)

        cancel()
    }

    fun start() {
        listener.loading()

        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermission()
        } else {
            startRecording()
        }
    }

    private fun requestPermission() {
        listener.needPermission { wasGranted ->
            if(wasGranted) {
                startRecording()
            }
        }
    }


    @Throws(SecurityException::class)
    private fun createAudioRecorder(): AudioRecord {
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            16000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            16000 * 2 * 5
        )

        this.recorder = recorder

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            recorder.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER)
        }

        return recorder
    }

    private suspend fun preloadModels() {
        recognizer.preload()
    }

    private fun expandSpaceIfAllowed(): Boolean {
        if(canExpandSpace) {
            // Allocate an extra 30 seconds
            val newSampleBuffer = FloatBuffer.allocate(floatSamples.capacity() + 16000 * 30)
            //Log.d("AudioRecognizer", "Allocating extra space: ${floatSamples.capacity() / 16000} -> ${newSampleBuffer.capacity() / 16000}")
            newSampleBuffer.put(floatSamples.array(), 0, floatSamples.capacity() - floatSamples.remaining())
            floatSamples = newSampleBuffer
            return true
        }
        return false
    }

    private suspend fun recordingJob(recorder: AudioRecord, vad: VadModel?): Int {
        // The host sets the gesture before capture begins; hold sessions never
        // auto-finalize, even when the stop-on-silence preference is enabled.
        val trigger = settings.recordingConfiguration.trigger()
        var hasTalked = false
        var anyNoiseAtAll = false

        val canMicBeBlocked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(SensorPrivacyManager::class.java) as SensorPrivacyManager).supportsSensorToggle(
                SensorPrivacyManager.Sensors.MICROPHONE
            )
        } else {
            false
        }
        var isMicBlocked = false

        val vadSampleBuffer = ShortBuffer.allocate(480)
        var numConsecutiveNonSpeech = 0
        var numConsecutiveSpeech = 0

        val samples = ShortArray(1600)
        var nextRouteCheck = 0L

        while (isRecording) {
            yield()
            val nRead = recorder.read(samples, 0, 1600, AudioRecord.READ_BLOCKING)
            if (nRead < 0) return nRead
            if (nRead == 0) continue
            yield()

            var isRunningOutOfSpace = (streaming == null && floatSamples.remaining() < nRead.coerceAtLeast(1600)) && !expandSpaceIfAllowed()

            val finalizeOnSilence = SilenceStopPolicy.shouldFinalize(
                enabled = stopOnSilence,
                trigger = trigger,
                consecutiveSilentFrames = numConsecutiveNonSpeech
            )
            if (isRunningOutOfSpace || finalizeOnSilence) {
                yield()
                withContext(Dispatchers.Main) {
                    finish()
                }
                return 0
            }

            // Run VAD
            if(stopOnSilence && vad != null) {
                var remainingSamples = nRead
                var offset = 0
                while (remainingSamples > 0) {
                    if (!vadSampleBuffer.hasRemaining()) {
                        val isSpeech = vad.isSpeech(vadSampleBuffer.array())
                        vadSampleBuffer.clear()
                        vadSampleBuffer.rewind()

                        if (!isSpeech) {
                            numConsecutiveNonSpeech++
                            numConsecutiveSpeech = 0
                        } else {
                            numConsecutiveNonSpeech = 0
                            numConsecutiveSpeech++
                        }
                    }

                    val samplesToRead = min(min(remainingSamples, 480), vadSampleBuffer.remaining())
                    for (i in 0 until samplesToRead) {
                        vadSampleBuffer.put(
                            samples[offset]
                        )
                        offset += 1
                        remainingSamples -= 1
                    }
                }
            }

            capture(samples, nRead)

            // Don't set hasTalked if the start sound may still be playing, otherwise on some
            // devices the rms just explodes and `hasTalked` is always true
            val startSoundPassed = (capturedSamples() > 16000 * 0.6)
            if (!startSoundPassed) {
                numConsecutiveSpeech = 0
                numConsecutiveNonSpeech = 0
            }

            var squares = 0.0
            for (index in 0 until nRead) {
                val sample = samples[index].toDouble() / Short.MAX_VALUE
                squares += sample * sample
            }
            val rms = sqrt(squares / nRead).toFloat()

            if (startSoundPassed && ((rms > 0.01) || (numConsecutiveSpeech > 8))) {
                hasTalked = true
            }

            if (rms > 0.0001) {
                anyNoiseAtAll = true
                isMicBlocked = false
            }

            // Check if mic is blocked
            val blockCheckTimePassed = (capturedSamples() > 2 * 16000) // two seconds
            if (!anyNoiseAtAll && canMicBeBlocked && blockCheckTimePassed) {
                isMicBlocked = true
            }

            val magnitude = (1.0f - 0.1f.pow(24.0f * rms))

            val state = if (hasTalked) {
                MagnitudeState.TALKING
            } else if (isMicBlocked) {
                MagnitudeState.MIC_MAY_BE_BLOCKED
            } else {
                MagnitudeState.NOT_TALKED_YET
            }

            yield()
            withContext(Dispatchers.Main) {
                if (isRecording && this@AudioRecognizer.recorder === recorder) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now >= nextRouteCheck) {
                        nextRouteCheck = now + 500
                        val updated = microphoneState(recorder)
                        if (updated !== microphoneState) {
                            microphoneState = updated
                            listener.microphoneChanged(updated)
                        }
                    }
                    listener.updateMagnitude(magnitude, state)
                }
            }

            // Skip ahead as much as possible, in case we are behind (taking more than
            // 100ms to process 100ms)
            while (true) {
                yield()
                val nRead2 = recorder.read(
                    samples, 0, 1600, AudioRecord.READ_NON_BLOCKING
                )
                if (nRead2 > 0) {
                    if (streaming == null && floatSamples.remaining() < nRead2 && !expandSpaceIfAllowed()) {
                        yield()
                        withContext(Dispatchers.Main) {
                            finish()
                        }
                        break
                    }
                    capture(samples, nRead2)
                } else {
                    break
                }
            }
        }
        return 0
    }

    private fun createVad(): VadModel {
        return Vad.builder().setModel(Model.WEB_RTC_GMM).setMode(Mode.VERY_AGGRESSIVE)
            .setFrameSize(FrameSize.FRAME_SIZE_480).setSampleRate(SampleRate.SAMPLE_RATE_16K)
            .setSpeechDurationMs(150).setSilenceDurationMs(300).build()
    }

    private fun startRecorder(preferBluetoothMic: Boolean): AudioRecord {
        val recorder = createAudioRecorder()
        // Route the live recorder without replacing it when the user switches mics.
        if (preferBluetoothMic || bluetoothInputAvailable()) {
            selectMicrophone(recorder, preferBluetoothMic)
        }
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        return recorder
    }

    private suspend fun captureAudio(recorder: AudioRecord): Int =
        if (stopOnSilence) createVad().use { recordingJob(recorder, it) } else recordingJob(recorder, null)

    private fun createRecorderAndJob(preferBluetoothMic: Boolean): MicrophoneDeviceState {
        val initialRecorder = startRecorder(preferBluetoothMic)
        isRecording = true

        val epoch = sessions.current()
        recorderJob = lifecycleScope.launch(Dispatchers.Default) {
            try {
                var result = captureAudio(initialRecorder)
                if (result == AudioRecord.ERROR_DEAD_OBJECT) {
                    // A disconnect can invalidate the platform recorder. Keep the session's
                    // buffers and inference queue while recovering once on the phone mic.
                    val replacement = withContext(Dispatchers.Main) {
                        if (!isRecording || sessions.current() != epoch) return@withContext null
                        initialRecorder.release()
                        this@AudioRecognizer.recorder = null
                        microphoneSwitch = null
                        clearCommunicationDevice()
                        startRecorder(preferBluetoothMic = false).also { newRecorder ->
                            val previousPreference = microphoneState?.bluetoothPreferredByUser
                            microphoneState = null
                            val updated = microphoneState(newRecorder)
                                .copy(bluetoothPreferredByUser = previousPreference ?: preferBluetoothMic)
                            microphoneState = updated
                            listener.microphoneChanged(updated)
                        }
                    }
                    if (replacement != null) result = captureAudio(replacement)
                }
                if (result < 0) reportMicrophoneFailure(epoch)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                reportMicrophoneFailure(epoch)
            }
        }

        return microphoneState(initialRecorder).also { microphoneState = it }
    }

    private suspend fun reportMicrophoneFailure(epoch: Long) {
        sessions.report(epoch, eligible = { isRecording }) {
            reset()
            listener.microphoneFailed()
        }
    }

    private fun startRecording() {
        val epoch = sessions.begin()
        if (diagnosticAdmission == null) {
            diagnosticAdmission = org.futo.voiceinput.shared.opencl.VoiceWorkGate.acquire()
            if (diagnosticAdmission == null) { listener.cancelled(); return }
        }
        // The callback exists only when the recognizer has segment capability
        // (StreamingFinalRecognizer). Publication additionally requires the
        // shared opt-in; without it recognition stays final-only end to end.
        val segmentPreview = settings.segmentPreview
        streaming?.beginRecording { text ->
            lifecycleScope.launch(Dispatchers.Main) {
                if (segmentPreview && isRecording && sessions.current() == epoch) listener.recordingPreview(text)
            }
        }
        streamedSamples = 0
        val device = try {
            createRecorderAndJob(settings.recordingConfiguration.preferBluetoothMic)
        } catch (e: SecurityException) {
            // It's possible we may have lost permission, so let's just ask for permission again
            reset()
            requestPermission()
            return
        } catch (e: IllegalStateException) {
            reset()
            listener.microphoneFailed()
            return
        }

        focusAudio()

        loadModelJob = lifecycleScope.launch {
            withContext(Dispatchers.Default) {
                try {
                    preloadModels()
                } catch(_: InvalidModelException) {
                    reportFailure(epoch)
                }
            }
        }
        listener.recordingStarted(device)
    }

    private val runnerCallback: ModelInferenceCallback = object : ModelInferenceCallback {
        override fun updateStatus(state: InferenceState) {
            listener.decodingStatus(state)
        }

        override fun languageDetected(language: Language) {
            listener.languageDetected(language)
        }

        override fun partialResult(string: String) {
            if(isBlankResult(string)) return
            listener.partialResult(string)
        }
    }

    private suspend fun runModel(sessionEpoch: Long) {
        recorderJob?.join()
        loadModelJob?.join()

        val floatArray = floatSamples.array().sliceArray(0 until floatSamples.position())

        yield()
        val engineStartedAt = android.os.SystemClock.elapsedRealtime()
        val outputText = try {
             (streaming?.finish(runnerCallback) ?: recognizer.recognize(floatArray, runnerCallback)).trim()
        } catch (e: InvalidModelException) {
            // Alternate engines fail explicitly; never retry their session through Whisper.
            if (settings.modelRunConfiguration.engine == RecognitionEngine.Whisper) throw e
            reportFailure(sessionEpoch)
            return
        } catch (_: org.futo.voiceinput.shared.opencl.OpenClRecognitionException) {
            reportFailure(sessionEpoch)
            return
        } catch(e: InferenceCancelledException) {
            yield()
            return
        }

        val engineFinishedAt = android.os.SystemClock.elapsedRealtime()
        // stop_to_result is measured before editor commit; it is not a commit metric.
        // before_engine_ms covers ending capture and any wait for the model to load.
        val requested = when {
            streaming != null -> "cpu"
            settings.modelRunConfiguration.fastDictation && settings.modelRunConfiguration.experimentalOpenCl -> "fast"
            settings.modelRunConfiguration.experimentalOpenCl -> "opencl"
            else -> "stock"
        }
        org.futo.voiceinput.shared.opencl.OpenClDiagnostics.record(context,
            "phase=stop_to_result engine=${settings.modelRunConfiguration.engine.preferenceValue} ${if(streaming != null) "backend=cpu" else "backend_requested=$requested"} elapsed_ms=${engineFinishedAt-stoppedAt} before_engine_ms=${engineStartedAt-stoppedAt} engine_ms=${engineFinishedAt-engineStartedAt} audio_ms=${capturedSamples()/16}")
        val text = when {
            isBlankResult(outputText) -> ""
            else -> outputText
        }

        sessions.report(sessionEpoch) {
            releaseAdmission()
            listener.finished(text)
        }
    }

    private var stoppedAt = 0L
    private fun onFinishRecording() {
        stoppedAt = android.os.SystemClock.elapsedRealtime()
        recorderJob?.cancel()

        if (!isRecording) {
            throw IllegalStateException("Should not call onFinishRecording when not recording")
        }

        isRecording = false
        recorder?.stop()
        clearCommunicationDevice()

        listener.processing()

        val sessionEpoch = sessions.current()
        modelJob = lifecycleScope.launch {
            withContext(Dispatchers.Default) {
                runModel(sessionEpoch)
            }
        }
    }
}

/**
 * One recording session's terminal-outcome claim. [begin] ends any earlier session, so a
 * terminal report queued before reset()/cancel() loses its claim when delivered.
 */
internal class RecordingSessionGuard(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main
) {
    private val lock = Any()
    private var epoch = 0L
    private var claimed = false
    fun current(): Long = synchronized(lock) { epoch }
    fun begin(): Long = synchronized(lock) { epoch++; claimed = false; epoch }
    fun claim(observed: Long): Boolean = synchronized(lock) {
        if (observed != epoch || claimed) false else { claimed = true; true }
    }

    suspend fun report(observed: Long, eligible: () -> Boolean = { true }, deliver: () -> Unit) {
        withContext(dispatcher) {
            if (eligible() && claim(observed)) deliver()
        }
    }
}
