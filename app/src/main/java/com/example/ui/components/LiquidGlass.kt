package com.example.ui.components

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * Liquid Glass is Sonora's only visual engine. Every surface in the app is
 * built from these tokens and components; there is no rival aspect. The
 * palette stays monochrome glass over an artwork-tinted backdrop, in light
 * and dark alike.
 *
 * Performance rule: real blur is spent only on the backdrop artwork (one
 * full-screen layer, crossfaded on track change). Glass surfaces themselves
 * are translucent fills with specular borders, so lists never pay per-item
 * blur.
 *
 * Fase 3B: surfaces accept an artwork [tint] (see ArtworkTint.kt) that colors
 * the fill, sheen, edge refraction and shadow; null keeps the monochrome
 * palette. Refraction is faked with layered gradients (top specular edge,
 * side light falloff, bottom tint glow), never with per-surface RenderEffect.
 */
object LiquidGlassTokens {
  val radiusSmall = 14.dp
  val radiusMedium = 18.dp
  val radiusLarge = 22.dp
  val radiusExtraLarge = 28.dp
  val borderWidth = 1.dp
  val borderWidthFocused = 1.5.dp
  const val pressScale = 0.978f
  const val backdropBlurDp = 18
  const val disabledAlpha = 0.45f
}

/** How strongly a glass surface asserts itself over the backdrop. */
enum class GlassEmphasis {
  /** Quiet fill for rows and secondary containers. */
  Subtle,

  /** Default glass for cards, bars and controls. */
  Regular,

  /** Floating chrome: nav, mini-player, dialogs, snackbars. */
  Prominent,
}

@Composable
fun isGlassDarkMode(): Boolean =
  MaterialTheme.colorScheme.background.luminance() < 0.5f ||
    (isSystemInDarkTheme() && MaterialTheme.colorScheme.surface.luminance() < 0.5f)

/**
 * Ambient backdrop: static radial orbs in the glass palette plus the current
 * artwork, blurred once and crossfaded, under a legibility scrim. Redraws
 * only on track or theme changes (zero idle cost).
 */
@Composable
fun LiquidGlassBackdrop(
  artworkUrl: String?,
  modifier: Modifier = Modifier,
  tint: Color? = null,
) {
  val scheme = MaterialTheme.colorScheme
  val isDark = scheme.background.luminance() < 0.5f
  val animatedTint by
    animateColorAsState(
      targetValue = tint ?: Color.Transparent,
      animationSpec = tween(durationMillis = 550),
      label = "backdrop_tint",
    )
  val hasTint = tint != null
  val primaryBase = if (hasTint) animatedTint else scheme.primary
  val tertiaryBase = if (hasTint) lerp(animatedTint, scheme.tertiary, 0.45f) else scheme.tertiary
  val secondaryBase =
    if (hasTint) lerp(animatedTint, scheme.secondary, 0.55f) else scheme.secondary
  val primaryOrb = primaryBase.copy(alpha = if (isDark) 0.30f else 0.20f)
  val tertiaryOrb = tertiaryBase.copy(alpha = if (isDark) 0.24f else 0.17f)
  val secondaryOrb = secondaryBase.copy(alpha = if (isDark) 0.20f else 0.14f)

  Box(modifier = modifier.fillMaxSize().background(scheme.background)) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(primaryOrb, Color.Transparent),
            center = Offset(size.width * 0.18f, size.height * 0.14f),
            radius = size.maxDimension * 0.55f,
          ),
        radius = size.maxDimension * 0.55f,
        center = Offset(size.width * 0.18f, size.height * 0.14f),
      )
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(tertiaryOrb, Color.Transparent),
            center = Offset(size.width * 0.88f, size.height * 0.36f),
            radius = size.maxDimension * 0.50f,
          ),
        radius = size.maxDimension * 0.50f,
        center = Offset(size.width * 0.88f, size.height * 0.36f),
      )
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(secondaryOrb, Color.Transparent),
            center = Offset(size.width * 0.35f, size.height * 0.86f),
            radius = size.maxDimension * 0.52f,
          ),
        radius = size.maxDimension * 0.52f,
        center = Offset(size.width * 0.35f, size.height * 0.86f),
      )
    }

    if (!artworkUrl.isNullOrBlank()) {
      Crossfade(
        targetState = artworkUrl,
        animationSpec = tween(durationMillis = 550),
        label = "artwork_aura",
      ) { currentUrl ->
        val blurModifier =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.blur(
              radius = LiquidGlassTokens.backdropBlurDp.dp,
              edgeTreatment = BlurredEdgeTreatment.Rectangle,
            )
          } else {
            Modifier
          }
        AsyncImage(
          model = currentUrl,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier =
            Modifier.fillMaxSize().then(blurModifier).alpha(if (isDark) 0.24f else 0.14f),
        )
      }
      // Legibility scrim: denser toward the bottom, where chrome and text sit.
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(
              Brush.verticalGradient(
                colors =
                  listOf(
                    scheme.background.copy(alpha = 0.30f),
                    scheme.background.copy(alpha = 0.68f),
                    scheme.background.copy(alpha = 0.92f),
                  )
              )
            )
      )
    }
  }
}

/**
 * The one glass surface: translucent frosted fill, diagonal specular sheen,
 * luminous top edge, soft shadow at [GlassEmphasis.Prominent], spring press
 * physics, and visible focus/selected/disabled states.
 */
@Composable
fun LiquidGlassSurface(
  modifier: Modifier = Modifier,
  shape: Shape = RoundedCornerShape(LiquidGlassTokens.radiusLarge),
  highlighted: Boolean = false,
  glassAlpha: Float? = null,
  emphasis: GlassEmphasis = GlassEmphasis.Regular,
  enabled: Boolean = true,
  selected: Boolean = highlighted,
  onClick: (() -> Unit)? = null,
  tint: Color? = null,
  content: @Composable BoxScope.() -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val isDark = scheme.background.luminance() < 0.5f
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val focused by interactionSource.collectIsFocusedAsState()

  val pressScale by
    animateFloatAsState(
      targetValue =
        if (pressed && onClick != null && enabled) LiquidGlassTokens.pressScale else 1f,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMediumLow,
        ),
      label = "glass_press_scale",
    )

  val baseAlpha =
    glassAlpha
      ?: when (emphasis) {
        GlassEmphasis.Subtle -> if (isDark) 0.36f else 0.52f
        GlassEmphasis.Regular -> if (isDark) 0.44f else 0.64f
        GlassEmphasis.Prominent -> if (isDark) 0.58f else 0.78f
      }
  val animatedTint by
    animateColorAsState(
      targetValue = tint ?: Color.Transparent,
      animationSpec = tween(durationMillis = 550),
      label = "glass_tint",
    )
  val hasTint = tint != null
  val neutralFill =
    when {
      highlighted ->
        scheme.primaryContainer.copy(
          alpha = if (glassAlpha != null) baseAlpha else (baseAlpha + 0.08f).coerceAtMost(0.88f)
        )
      else -> scheme.surfaceContainerHigh.copy(alpha = baseAlpha)
    }
  // The artwork tint dyes the glass itself, stronger when highlighted, but
  // never enough to fight the text sitting on it.
  val targetFill =
    if (hasTint) {
      lerp(
        neutralFill,
        animatedTint.copy(alpha = neutralFill.alpha),
        if (highlighted) 0.22f else 0.14f,
      )
    } else {
      neutralFill
    }
  val animatedFill by
    animateColorAsState(
      targetValue = targetFill,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "glass_fill",
    )

  val topHighlight =
    when {
      focused -> scheme.primary.copy(alpha = 0.85f)
      isDark -> Color.White.copy(alpha = if (highlighted) 0.38f else 0.26f)
      else -> Color.White.copy(alpha = 0.88f)
    }
  val bottomBorder =
    when {
      focused -> scheme.primary.copy(alpha = 0.65f)
      highlighted -> scheme.primary.copy(alpha = 0.45f)
      hasTint -> animatedTint.copy(alpha = if (isDark) 0.42f else 0.38f)
      else -> scheme.outlineVariant.copy(alpha = if (isDark) 0.30f else 0.48f)
    }
  val sheenStart =
    if (isDark) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.42f)
  val sheenEnd =
    if (hasTint) animatedTint.copy(alpha = 0.16f) else scheme.primary.copy(alpha = 0.04f)
  val refractionEdge =
    if (hasTint) animatedTint.copy(alpha = if (isDark) 0.20f else 0.16f)
    else Color.White.copy(alpha = if (isDark) 0.06f else 0.18f)

  val clickModifier =
    if (onClick != null) {
      Modifier.semantics(mergeDescendants = false) {
          role = Role.Button
          this.selected = selected
        }
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(color = scheme.primary),
          enabled = enabled,
          onClick = onClick,
        )
    } else {
      Modifier
    }

  val shadowModifier =
    if (emphasis == GlassEmphasis.Prominent) {
      Modifier.shadow(
        elevation = 14.dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.18f),
        spotColor =
          if (hasTint) animatedTint.copy(alpha = if (isDark) 0.45f else 0.28f)
          else Color.Black.copy(alpha = if (isDark) 0.55f else 0.18f),
      )
    } else {
      Modifier
    }

  Box(
    modifier =
      modifier
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
          alpha = if (enabled) 1f else LiquidGlassTokens.disabledAlpha
        }
        .then(shadowModifier)
        .clip(shape)
        .background(animatedFill)
        // Diagonal specular sheen, dyed by the artwork tint at the far corner.
        .background(
          Brush.linearGradient(
            colors = listOf(sheenStart, Color.Transparent, Color.Transparent, sheenEnd)
          )
        )
        // Edge refraction: light catches the top rim and the side walls and
        // pools as tint glow along the bottom, like a thick glass slab.
        .background(
          Brush.verticalGradient(
            colorStops =
              arrayOf(
                0f to Color.White.copy(alpha = if (isDark) 0.14f else 0.34f),
                0.16f to Color.Transparent,
                0.82f to Color.Transparent,
                1f to refractionEdge,
              )
          )
        )
        .background(
          Brush.horizontalGradient(
            colorStops =
              arrayOf(
                0f to refractionEdge,
                0.07f to Color.Transparent,
                0.93f to Color.Transparent,
                1f to refractionEdge,
              )
          )
        )
        .border(
          width =
            if (focused) LiquidGlassTokens.borderWidthFocused
            else LiquidGlassTokens.borderWidth,
          brush =
            Brush.verticalGradient(
              colors =
                listOf(
                  topHighlight,
                  Color.White.copy(alpha = if (isDark) 0.08f else 0.30f),
                  bottomBorder,
                )
            ),
          shape = shape,
        )
        .then(clickModifier),
    content = content,
  )
}

@Composable
fun LiquidGlassChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leadingIcon: ImageVector? = null,
  enabled: Boolean = true,
) {
  val scheme = MaterialTheme.colorScheme
  val scale by
    animateFloatAsState(
      targetValue = if (selected) 1.02f else 1f,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMediumLow,
        ),
      label = "chip_scale",
    )
  val contentColor by
    animateColorAsState(
      targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "chip_content",
    )

  LiquidGlassSurface(
    shape = CircleShape,
    highlighted = selected,
    selected = selected,
    enabled = enabled,
    glassAlpha = if (selected) 0.78f else 0.44f,
    onClick = onClick,
    modifier =
      modifier
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .minimumInteractiveComponentSize(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
      if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = contentColor,
          modifier = Modifier.size(16.dp),
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = contentColor,
        maxLines = 1,
      )
    }
  }
}

@Composable
fun LiquidGlassIconButton(
  onClick: () -> Unit,
  icon: ImageVector,
  contentDescription: String,
  modifier: Modifier = Modifier,
  tint: Color = MaterialTheme.colorScheme.onSurface,
  highlighted: Boolean = false,
  size: Dp = 48.dp,
  iconSize: Dp = 22.dp,
  enabled: Boolean = true,
  compact: Boolean = false,
) {
  LiquidGlassSurface(
    shape = CircleShape,
    highlighted = highlighted,
    selected = highlighted,
    enabled = enabled,
    glassAlpha = if (highlighted) 0.76f else 0.46f,
    onClick = onClick,
    modifier =
      modifier
        .size(size)
        .then(if (compact) Modifier else Modifier.minimumInteractiveComponentSize())
        .semantics { this.contentDescription = contentDescription },
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(iconSize),
      )
    }
  }
}

/**
 * Circular glass button with free content, for transport controls that swap
 * icon for a spinner. [filled] paints the primary disc inside the glass rim
 * for the main play/pause action.
 */
@Composable
fun LiquidGlassCircleButton(
  onClick: () -> Unit,
  contentDescription: String,
  modifier: Modifier = Modifier,
  size: Dp = 56.dp,
  highlighted: Boolean = false,
  filled: Boolean = false,
  enabled: Boolean = true,
  content: @Composable BoxScope.() -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  LiquidGlassSurface(
    shape = CircleShape,
    highlighted = highlighted || filled,
    selected = highlighted,
    enabled = enabled,
    emphasis = GlassEmphasis.Prominent,
    glassAlpha = if (highlighted || filled) 0.80f else 0.52f,
    onClick = onClick,
    modifier =
      modifier
        .size(size)
        .minimumInteractiveComponentSize()
        .semantics { this.contentDescription = contentDescription },
  ) {
    if (filled) {
      Box(
        modifier =
          Modifier.fillMaxSize().padding(3.dp).clip(CircleShape).background(scheme.primary)
      )
    }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize(), content = content)
  }
}

/** Primary/secondary action button in glass; replaces Material buttons. */
@Composable
fun LiquidGlassButton(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leadingIcon: ImageVector? = null,
  prominent: Boolean = false,
  enabled: Boolean = true,
) {
  val scheme = MaterialTheme.colorScheme
  LiquidGlassSurface(
    shape = CircleShape,
    highlighted = prominent,
    enabled = enabled,
    emphasis = if (prominent) GlassEmphasis.Prominent else GlassEmphasis.Regular,
    glassAlpha = if (prominent) 0.84f else 0.52f,
    onClick = onClick,
    modifier = modifier.minimumInteractiveComponentSize(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
    ) {
      if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = if (prominent) scheme.onPrimaryContainer else scheme.onSurface,
          modifier = Modifier.size(18.dp),
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = if (prominent) scheme.onPrimaryContainer else scheme.onSurface,
        maxLines = 1,
      )
    }
  }
}

/** Quiet text action in glass; replaces Material text buttons. */
@Composable
fun LiquidGlassTextButton(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  LiquidGlassSurface(
    shape = CircleShape,
    enabled = enabled,
    emphasis = GlassEmphasis.Subtle,
    onClick = onClick,
    modifier = modifier.minimumInteractiveComponentSize(),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.primary,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
    )
  }
}

/** Snackbar content in prominent glass, for the Scaffold snackbar host. */
@Composable
fun LiquidGlassSnackbar(
  message: String,
  modifier: Modifier = Modifier,
) {
  LiquidGlassSurface(
    shape = RoundedCornerShape(LiquidGlassTokens.radiusMedium),
    emphasis = GlassEmphasis.Prominent,
    modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
  }
}

/** Slider colors matched to the glass deck it sits on. */
@Composable
fun liquidGlassSliderColors(tint: Color? = null): SliderColors {
  val scheme = MaterialTheme.colorScheme
  val accent = tint ?: scheme.primary
  return SliderDefaults.colors(
    thumbColor = accent,
    activeTrackColor = accent,
    inactiveTrackColor = scheme.surfaceContainerHighest.copy(alpha = 0.55f),
    disabledThumbColor = scheme.onSurface.copy(alpha = 0.38f),
    disabledActiveTrackColor = scheme.onSurface.copy(alpha = 0.38f),
    disabledInactiveTrackColor = scheme.surfaceContainerHighest.copy(alpha = 0.30f),
  )
}

/** Menu/sheet container color: near-opaque glass so text stays legible. */
@Composable
fun liquidGlassMenuContainerColor(): Color =
  MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)

data class GlassNavDestination<T>(
  val key: T,
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

@Composable
fun <T> LiquidGlassNavBar(
  destinations: List<GlassNavDestination<T>>,
  selectedKey: T,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .windowInsetsPadding(WindowInsets.navigationBars)
        .padding(horizontal = 16.dp, vertical = 8.dp)
  ) {
    LiquidGlassSurface(
      shape = RoundedCornerShape(LiquidGlassTokens.radiusExtraLarge),
      emphasis = GlassEmphasis.Prominent,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
      ) {
        destinations.forEach { dest ->
          val selected = dest.key == selectedKey
          val pillColor by
            animateColorAsState(
              targetValue =
                if (selected) scheme.primaryContainer.copy(alpha = 0.85f) else Color.Transparent,
              animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
              label = "nav_pill_bg",
            )
          val itemColor by
            animateColorAsState(
              targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
              animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
              label = "nav_item_fg",
            )

          Box(
            contentAlignment = Alignment.Center,
            modifier =
              Modifier.weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(22.dp))
                .background(pillColor)
                .semantics(mergeDescendants = false) {
                  role = Role.Tab
                  this.selected = selected
                  contentDescription = dest.label
                }
                .clickable { onSelect(dest.key) }
                .padding(vertical = 8.dp, horizontal = 6.dp)
                .testTag(dest.testTag),
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(
                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                contentDescription = null,
                tint = itemColor,
                modifier = Modifier.size(22.dp),
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = dest.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = itemColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun <T> LiquidGlassNavRail(
  destinations: List<GlassNavDestination<T>>,
  selectedKey: T,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme

  Box(modifier = modifier.fillMaxHeight().padding(start = 12.dp, top = 12.dp, bottom = 12.dp)) {
    LiquidGlassSurface(
      shape = RoundedCornerShape(LiquidGlassTokens.radiusExtraLarge),
      emphasis = GlassEmphasis.Prominent,
      modifier = Modifier.fillMaxHeight().width(86.dp),
    ) {
      Column(
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().padding(vertical = 16.dp, horizontal = 8.dp),
      ) {
        destinations.forEach { dest ->
          val selected = dest.key == selectedKey
          val pillColor by
            animateColorAsState(
              targetValue =
                if (selected) scheme.primaryContainer.copy(alpha = 0.85f) else Color.Transparent,
              animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
              label = "rail_pill_bg",
            )
          val itemColor by
            animateColorAsState(
              targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
              animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
              label = "rail_item_fg",
            )

          Box(
            contentAlignment = Alignment.Center,
            modifier =
              Modifier.fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(20.dp))
                .background(pillColor)
                .semantics(mergeDescendants = false) {
                  role = Role.Tab
                  this.selected = selected
                  contentDescription = dest.label
                }
                .clickable { onSelect(dest.key) }
                .padding(vertical = 10.dp)
                .testTag(dest.testTag),
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(
                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                contentDescription = null,
                tint = itemColor,
                modifier = Modifier.size(22.dp),
              )
              Spacer(modifier = Modifier.height(3.dp))
              Text(
                text = dest.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = itemColor,
                maxLines = 1,
              )
            }
          }
        }
      }
    }
  }
}
