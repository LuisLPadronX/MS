package com.example

import com.example.ui.components.dominantArtworkColor
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkTintTest {
  private fun argb(r: Int, g: Int, b: Int): Int =
    (0xFF shl 24) or (r shl 16) or (g shl 8) or b

  @Test
  fun dominantArtworkColor_picksVibrantHueOverGrayBackground() {
    // Mostly gray cover with a strong red subject: red must win.
    val pixels = IntArray(100) { argb(128, 128, 128) }
    for (i in 0 until 30) pixels[i] = argb(220, 30, 40)
    val color = dominantArtworkColor(pixels)
    assertNotNull(color)
    assertTrue(color!!.red > color.green + 0.2f)
    assertTrue(color.red > color.blue + 0.2f)
  }

  @Test
  fun dominantArtworkColor_grayscaleCoverStaysNeutral() {
    val pixels = IntArray(100) { argb(90, 90, 90) }
    val color = dominantArtworkColor(pixels)
    assertNotNull(color)
    val spread =
      maxOf(color!!.red, color.green, color.blue) -
        minOf(color.red, color.green, color.blue)
    assertTrue(spread < 0.05f)
  }

  @Test
  fun dominantArtworkColor_emptyOrTransparentReturnsNull() {
    assertNull(dominantArtworkColor(IntArray(0)))
    assertNull(dominantArtworkColor(IntArray(16) { 0 }))
  }

  @Test
  fun dominantArtworkColor_normalizesLightnessForGlass() {
    // Very dark blue cover: tint must be lifted into the legible range.
    val pixels = IntArray(100) { argb(8, 16, 90) }
    val color = dominantArtworkColor(pixels)
    assertNotNull(color)
    assertTrue(color!!.blue > 0.35f)
  }
}
