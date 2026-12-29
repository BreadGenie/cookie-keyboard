package org.futo.voiceinput.shared

/**
 * Segment preview is shared between the host editor and the recognizer so both
 * agree on one off-by-default preference. The persisted key is unchanged so an
 * explicit user choice survives upgrades.
 */
object SegmentPreviewSetting {
    const val KEY = "voice_segment_preview"
    const val DEFAULT_ENABLED = false
}

/**
 * Whether a recognizer publishes completed segments while a recording is in
 * progress. This is a capability of the active recognizer, not of a model
 * family name: any engine that implements [StreamingFinalRecognizer] can drive
 * segment preview, and other engines keep final-only delivery.
 */
enum class SegmentPreviewCapability { Available, Unavailable }

fun FinalRecognizer.segmentPreviewCapability(): SegmentPreviewCapability =
    if (this is StreamingFinalRecognizer) SegmentPreviewCapability.Available
    else SegmentPreviewCapability.Unavailable
