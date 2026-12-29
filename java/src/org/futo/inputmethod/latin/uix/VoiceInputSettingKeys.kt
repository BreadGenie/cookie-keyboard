package org.futo.inputmethod.latin.uix

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

val ENABLE_SOUND = SettingsKey(
    key = booleanPreferencesKey("enable_sounds"),
    default = true
)

val VERBOSE_PROGRESS = SettingsKey(
    key = booleanPreferencesKey("verbose_progress"),
    default = false
)

val ENABLE_ENGLISH = SettingsKey(
    key = booleanPreferencesKey("enable_english"),
    default = true
)

val ENABLE_MULTILINGUAL = SettingsKey(
    key = booleanPreferencesKey("enable_multilingual"),
    default = false
)

val DISALLOW_SYMBOLS = SettingsKey(
    key = booleanPreferencesKey("disallow_symbols"),
    default = true
)

val PREFER_BLUETOOTH = SettingsKey(
    key = booleanPreferencesKey("prefer_bluetooth_recording"),
    default = false
)

val CAN_EXPAND_SPACE = SettingsKey(
    key = booleanPreferencesKey("can_expand_space"),
    default = true
)

val AUDIO_FOCUS = SettingsKey(
    key = booleanPreferencesKey("request_audio_focus"),
    default = true
)

// Opt-in: stop tap-to-toggle dictation after 15 continuous seconds of silence.
// Kept under the existing preference key so saved user choices carry over; new
// installs and upgrades default to off (hold-to-talk always ends on release).
val USE_VAD_AUTOSTOP = SettingsKey(
    key = booleanPreferencesKey("use_vad_autostop"),
    default = false
)

// Opt-in segment preview. Key and default live in voiceinput-shared so the host
// and the recognizer agree on one off-by-default setting. Availability depends
// on the recognizer's segment capability, not on a model family.
val SEGMENT_PREVIEW = SettingsKey(
    key = booleanPreferencesKey(org.futo.voiceinput.shared.SegmentPreviewSetting.KEY),
    default = org.futo.voiceinput.shared.SegmentPreviewSetting.DEFAULT_ENABLED
)

val ENGLISH_MODEL_INDEX = SettingsKey(
    key = intPreferencesKey("english_model_index"),
    default = 0
)

val MULTILINGUAL_MODEL_INDEX = SettingsKey(
    key = intPreferencesKey("multilingual_model_index"),
    default = 1
)

val LANGUAGE_TOGGLES = SettingsKey(
    key = stringSetPreferencesKey("enabled_languages"),
    default = setOf()
)

val USE_PERSONAL_DICT = SettingsKey(
    key = booleanPreferencesKey("use_personal_dict_voice_input"),
    default = true
)

// Preview opt-in. Stock FUTO remains the default after install and upgrade.
val EXPERIMENTAL_OPENCL = SettingsKey(
    key = booleanPreferencesKey("experimental_opencl_preview"),
    default = false
)

// Everyday Fast dictation. Available only under EXPERIMENTAL_OPENCL; off by
// default so existing saved settings never migrate.
val EXPERIMENTAL_OPENCL_FAST = SettingsKey(
    key = booleanPreferencesKey("experimental_opencl_fast"),
    default = false
)

// Stable engine identifiers; missing preferences resolve from verified Parakeet readiness.
val VOICE_INPUT_ENGINE = SettingsKey(
    key = androidx.datastore.preferences.core.stringPreferencesKey("voice_input_engine"),
    default = ""
)

// CPU threads for Parakeet and Cohere Transcribe; a change reloads the model.
val VOICE_INPUT_THREADS = SettingsKey(
    key = androidx.datastore.preferences.core.intPreferencesKey("voice_input_threads"),
    default = org.futo.voiceinput.shared.sherpa.SherpaThreads.DEFAULT
)

// Curated model picker selection. Empty keeps the legacy locale-based import and
// engine resolution; a saved id is honored only while its model is verified ready.
val VOICE_INPUT_MODEL_ID = SettingsKey(
    key = androidx.datastore.preferences.core.stringPreferencesKey("voice_input_model_id"),
    default = ""
)

val VOICE_INPUT_MODEL_FILE = SettingsKey(
    key = androidx.datastore.preferences.core.stringPreferencesKey("voice_input_model_file"),
    default = ""
)
