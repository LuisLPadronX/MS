package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dominant-color extraction for the Liquid Glass tint, using only Coil (already
 * in the project) and a small pure-Kotlin histogram. No new dependency.
 *
 * The artwork is requested at 96 px through Coil's memory/disk cache (the same
 * URL the backdrop and cover already load), scaled to 32x32 and sampled once
 * per track on a background dispatcher. Any failure (no artwork, network,
 * non-bitmap drawable) yields null and the glass falls back to the monochrome
 * palette: degradation is silent and safe.
 *
 * While a new track's tint loads, the previous tint is kept so the glass
 * crossfades instead of flashing monochrome between tracks.
 */
@Composable
fun rememberArtworkTint(artworkUrl: String?): Color? {
  val context = LocalContext.current
  var tint by remember { mutableStateOf<Color?>(null) }

  LaunchedEffect(artworkUrl) {
    if (artworkUrl.isNullOrBlank()) {
      tint = null
      return@LaunchedEffect
    }
    val extracted =
      runCatching {
          val request =
            ImageRequest.Builder(context)
              .data(artworkUrl)
              .size(96)
              .allowHardware(false)
              .build()
          val result = context.imageLoader.execute(request)
          val bitmap = (result as? SuccessResult)?.drawable as? BitmapDrawable
          bitmap?.bitmap?.let { source ->
            withContext(Dispatchers.Default) {
              val scaled = Bitmap.createScaledBitmap(source, 32, 32, true)
              val pixels = IntArray(32 * 32)
              scaled.getPixels(pixels, 0, 32, 0, 0, 32, 32)
              if (scaled !== source) scaled.recycle()
              dominantArtworkColor(pixels)
            }
          }
        }
        .getOrNull()
    tint = extracted
  }

  return tint
}

/**
 * Picks the dominant vibrant hue from packed ARGB [pixels] with a 12-bin hue
 * histogram weighted by saturation and mid-range value (near-black, near-white
 * and gray pixels barely vote). The winning bin is averaged with its neighbors
 * so hues near a bin edge do not split. Grayscale artwork falls back to its
 * average gray. The result is normalized to a glass-friendly lightness and
 * saturation so it can tint translucent surfaces without hurting legibility.
 *
 * Pure function over raw pixels: unit-testable on the JVM.
 */
internal fun dominantArtworkColor(pixels: IntArray): Color? {
  if (pixels.isEmpty()) return null

  val binWeight = DoubleArray(12)
  val binR = DoubleArray(12)
  val binG = DoubleArray(12)
  val binB = DoubleArray(12)
  var grayWeight = 0.0
  var grayR = 0.0
  var grayG = 0.0
  var grayB = 0.0

  for (pixel in pixels) {
    val a = (pixel ushr 24) and 0xFF
    if (a < 128) continue
    val r = ((pixel shr 16) and 0xFF) / 255.0
    val g = ((pixel shr 8) and 0xFF) / 255.0
    val b = (pixel and 0xFF) / 255.0
    val (hue, saturation, value) = rgbToHsv(r, g, b)

    // Every opaque pixel votes for the grayscale fallback.
    grayWeight += 1.0
    grayR += r
    grayG += g
    grayB += b

    // Vibrant vote: saturated, neither crushed black nor blown white.
    val valueWeight = 1.0 - abs(value - 0.55) / 0.55
    val weight = saturation * saturation * max(0.0, valueWeight)
    if (weight <= 0.01) continue
    val bin = ((hue / 30.0).toInt() % 12 + 12) % 12
    binWeight[bin] += weight
    binR[bin] += r * weight
    binG[bin] += g * weight
    binB[bin] += b * weight
  }

  if (grayWeight == 0.0) return null

  val bestBin = binWeight.indices.maxByOrNull { binWeight[it] } ?: 0
  val vibrantWeight = binWeight[bestBin]
  // Require a meaningful share of vibrant pixels before trusting a hue;
  // otherwise the cover is effectively monochrome and gray is honest.
  if (vibrantWeight < grayWeight * 0.02) {
    return normalizeForGlass(grayR / grayWeight, grayG / grayWeight, grayB / grayWeight)
  }

  var weight = 0.0
  var r = 0.0
  var g = 0.0
  var b = 0.0
  for (offset in -1..1) {
    val bin = (bestBin + offset + 12) % 12
    val factor = if (offset == 0) 1.0 else 0.5
    weight += binWeight[bin] * factor
    r += binR[bin] * factor
    g += binG[bin] * factor
    b += binB[bin] * factor
  }
  if (weight == 0.0) return null
  return normalizeForGlass(r / weight, g / weight, b / weight)
}

/** Clamps saturation/lightness into the range that tints glass legibly. */
private fun normalizeForGlass(r: Double, g: Double, b: Double): Color {
  val (hue, saturation, _) = rgbToHsv(r, g, b)
  val maxC = max(r, max(g, b))
  val minC = min(r, min(g, b))
  val lightness = (maxC + minC) / 2.0
  val clampedSaturation =
    if (saturation < 0.08) saturation else saturation.coerceIn(0.35, 0.75)
  val clampedLightness = lightness.coerceIn(0.42, 0.60)
  val (nr, ng, nb) = hslToRgb(hue, clampedSaturation, clampedLightness)
  return Color(
    red = nr.toFloat().coerceIn(0f, 1f),
    green = ng.toFloat().coerceIn(0f, 1f),
    blue = nb.toFloat().coerceIn(0f, 1f),
  )
}

private fun rgbToHsv(r: Double, g: Double, b: Double): Triple<Double, Double, Double> {
  val maxC = max(r, max(g, b))
  val minC = min(r, min(g, b))
  val delta = maxC - minC
  val hue =
    when {
      delta == 0.0 -> 0.0
      maxC == r -> 60.0 * (((g - b) / delta) % 6.0)
      maxC == g -> 60.0 * ((b - r) / delta + 2.0)
      else -> 60.0 * ((r - g) / delta + 4.0)
    }.let { if (it < 0) it + 360.0 else it }
  val saturation = if (maxC == 0.0) 0.0 else delta / maxC
  return Triple(hue, saturation, maxC)
}

private fun hslToRgb(hue: Double, saturation: Double, lightness: Double): Triple<Double, Double, Double> {
  val chroma = (1.0 - abs(2.0 * lightness - 1.0)) * saturation
  val x = chroma * (1.0 - abs((hue / 60.0) % 2.0 - 1.0))
  val m = lightness - chroma / 2.0
  val (r, g, b) =
    when {
      hue < 60 -> Triple(chroma, x, 0.0)
      hue < 120 -> Triple(x, chroma, 0.0)
      hue < 180 -> Triple(0.0, chroma, x)
      hue < 240 -> Triple(0.0, x, chroma)
      hue < 300 -> Triple(x, 0.0, chroma)
      else -> Triple(chroma, 0.0, x)
    }
  return Triple(r + m, g + m, b + m)
}
