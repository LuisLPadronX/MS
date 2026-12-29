package com.example

import com.example.player.CrossfadeMath
import com.example.player.EqPreset
import com.example.player.presetGainDb
import com.example.player.presetGainsMb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFxTest {

  @Test
  fun presetGainDb_interpolatesCurve() {
    assertEquals(6f, presetGainDb(EqPreset.BASS, 0f), 0.01f)
    assertEquals(0f, presetGainDb(EqPreset.BASS, 1f), 0.01f)
    assertEquals(1f, presetGainDb(EqPreset.BASS, 0.5f), 0.01f)
    assertEquals(5f, presetGainDb(EqPreset.BASS, 0.125f), 0.01f)
    assertEquals(0f, presetGainDb(EqPreset.FLAT, 0.37f), 0.01f)
  }

  @Test
  fun presetGainsMb_mapsToBandCount() {
    assertEquals(listOf(600, 400, 100, 0, 0), presetGainsMb(EqPreset.BASS, 5))
    assertEquals(listOf(600, 0), presetGainsMb(EqPreset.BASS, 2))
    assertEquals(emptyList<Int>(), presetGainsMb(EqPreset.BASS, 0))
  }

  @Test
  fun crossfadeGains_areEqualPower() {
    assertEquals(1f, CrossfadeMath.fadeOutGain(0f), 0.01f)
    assertEquals(0f, CrossfadeMath.fadeOutGain(1f), 0.01f)
    assertEquals(0f, CrossfadeMath.fadeInGain(0f), 0.01f)
    assertEquals(1f, CrossfadeMath.fadeInGain(1f), 0.01f)
    val midOut = CrossfadeMath.fadeOutGain(0.5f)
    val midIn = CrossfadeMath.fadeInGain(0.5f)
    assertEquals(1f, midOut * midOut + midIn * midIn, 0.01f)
  }

  @Test
  fun shouldArm_onlyNearNaturalEnd() {
    fun arm(
      position: Long = 176,
      duration: Long = 180,
      crossfade: Int = 6,
      canAdvance: Boolean = true,
      repeatOne: Boolean = false,
      playing: Boolean = true,
    ) =
      CrossfadeMath.shouldArm(position, duration, crossfade, canAdvance, repeatOne, playing)

    assertTrue(arm())
    assertFalse(arm(position = 100))
    assertFalse(arm(crossfade = 0))
    assertFalse(arm(canAdvance = false))
    assertFalse(arm(repeatOne = true))
    assertFalse(arm(playing = false))
    assertFalse(arm(position = 5, duration = 8))
  }
}
