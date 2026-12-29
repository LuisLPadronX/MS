package com.example.player

import android.media.audiofx.Equalizer
import android.util.Log
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Equalizer presets as gain curves (dB) over normalized band position
 * (0 = lowest band, 1 = highest), sampled at five reference points.
 * Devices expose different band counts/frequencies, so presets are curves
 * interpolated per device instead of fixed per-band values.
 */
enum class EqPreset(val label: String, val curveDb: List<Float>) {
  FLAT("Plano", listOf(0f, 0f, 0f, 0f, 0f)),
  BASS("Graves", listOf(6f, 4f, 1f, 0f, 0f)),
  VOCAL("Voces", listOf(-2f, 0f, 4f, 3f, 0f)),
  BRIGHT("Brillante", listOf(0f, 0f, 1f, 4f, 6f)),
  ROCK("Rock", listOf(5f, 2f, -1f, 2f, 5f)),
  CUSTOM("Personalizado", listOf(0f, 0f, 0f, 0f, 0f)),
}

/** Interpolated preset gain (dB) at a normalized band position in [0, 1]. */
fun presetGainDb(preset: EqPreset, normalizedPosition: Float): Float {
  val curve = preset.curveDb
  if (curve.size == 1) return curve.first()
  val clamped = normalizedPosition.coerceIn(0f, 1f)
  val scaled = clamped * (curve.size - 1)
  val lower = scaled.toInt().coerceAtMost(curve.size - 2)
  val fraction = scaled - lower
  return curve[lower] + (curve[lower + 1] - curve[lower]) * fraction
}

/** Preset gains in millibels for a device with [bandCount] bands. */
fun presetGainsMb(preset: EqPreset, bandCount: Int): List<Int> {
  if (bandCount <= 0) return emptyList()
  return (0 until bandCount).map { index ->
    val position = if (bandCount == 1) 0.5f else index.toFloat() / (bandCount - 1)
    (presetGainDb(preset, position) * 100f).roundToInt()
  }
}

/**
 * Crossfade math. Equal-power curves keep perceived loudness roughly
 * constant across the transition instead of dipping in the middle.
 */
object CrossfadeMath {

  /** Outgoing gain at [progress] in [0, 1]: 1 -> 0, equal-power. */
  fun fadeOutGain(progress: Float): Float =
    cos(progress.coerceIn(0f, 1f) * (Math.PI / 2.0)).toFloat()

  /** Incoming gain at [progress] in [0, 1]: 0 -> 1, equal-power. */
  fun fadeInGain(progress: Float): Float =
    sin(progress.coerceIn(0f, 1f) * (Math.PI / 2.0)).toFloat()

  /**
   * Whether a natural-end crossfade should arm now. Repeat-one restarts the
   * same track (no transition), very short tracks never arm, and there must
   * be somewhere to advance to.
   */
  fun shouldArm(
    positionSeconds: Long,
    durationSeconds: Long,
    crossfadeSeconds: Int,
    canAdvance: Boolean,
    repeatOne: Boolean,
    isPlaying: Boolean,
  ): Boolean {
    if (!isPlaying || repeatOne || !canAdvance) return false
    if (crossfadeSeconds <= 0) return false
    if (durationSeconds <= crossfadeSeconds + 2L) return false
    val remaining = durationSeconds - positionSeconds
    return remaining in 1..crossfadeSeconds.toLong()
  }

  /**
   * Whether to start preloading the incoming track for a true overlap:
   * earlier than [shouldArm] by [prepareLeadSeconds], so the second player
   * is buffered before the fade window opens. Same guards as [shouldArm].
   */
  fun shouldPrepareOverlap(
    positionSeconds: Long,
    durationSeconds: Long,
    crossfadeSeconds: Int,
    canAdvance: Boolean,
    repeatOne: Boolean,
    isPlaying: Boolean,
    prepareLeadSeconds: Long = 20L,
  ): Boolean {
    if (!isPlaying || repeatOne || !canAdvance) return false
    if (crossfadeSeconds <= 0) return false
    if (durationSeconds <= crossfadeSeconds + 2L) return false
    val remaining = durationSeconds - positionSeconds
    return remaining in 1..(crossfadeSeconds + prepareLeadSeconds)
  }
}

/** One equalizer band as the device reports it. */
data class EqBandInfo(
  val index: Int,
  val centerFreqHz: Int,
  val minLevelMb: Int,
  val maxLevelMb: Int,
)

/** Equalizer state for the UI: device bands plus the user's settings. */
data class EqUiState(
  val available: Boolean = false,
  val bands: List<EqBandInfo> = emptyList(),
  val enabled: Boolean = false,
  val preset: EqPreset = EqPreset.FLAT,
  val gainsMb: List<Int> = emptyList(),
  val crossfadeSeconds: Int = 0,
)

/**
 * Thin wrapper over Android's [Equalizer] audio effect, attached to the
 * ExoPlayer audio session. Chosen over custom DSP: zero CPU in our process,
 * works for every native stream (proxy, HLS, offline cache) and needs no
 * new dependency. Limits: it cannot touch the WebView fallback (separate
 * audio path, no session we own), band count/frequencies are whatever the
 * device offers, and some devices refuse to create the effect at all —
 * then [available] is false and the UI says so instead of failing.
 */
class EqualizerController(audioSessionId: Int) {

  private val equalizer: Equalizer? =
    runCatching { Equalizer(0, audioSessionId) }
      .onFailure { Log.w(TAG, "Equalizer unavailable on this device", it) }
      .getOrNull()

  val available: Boolean get() = equalizer != null

  val bands: List<EqBandInfo> =
    equalizer?.let { eq ->
      val range = eq.bandLevelRange
      (0 until eq.numberOfBands.toInt()).map { index ->
        EqBandInfo(
          index = index,
          centerFreqHz = eq.getCenterFreq(index.toShort()) / 1000,
          minLevelMb = range[0].toInt(),
          maxLevelMb = range[1].toInt(),
        )
      }
    } ?: emptyList()

  /** Applies [enabled] and per-band [gainsMb] (clamped to the device range). */
  fun apply(enabled: Boolean, gainsMb: List<Int>) {
    val eq = equalizer ?: return
    runCatching {
      eq.enabled = enabled
      if (enabled) {
        bands.forEach { band ->
          val gain = gainsMb.getOrNull(band.index) ?: 0
          eq.setBandLevel(
            band.index.toShort(),
            gain.coerceIn(band.minLevelMb, band.maxLevelMb).toShort(),
          )
        }
      }
    }.onFailure { Log.w(TAG, "Equalizer apply failed", it) }
  }

  fun release() {
    runCatching { equalizer?.release() }
  }

  private companion object {
    const val TAG = "SonoraEq"
  }
}
