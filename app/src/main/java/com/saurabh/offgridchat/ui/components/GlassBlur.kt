package com.saurabh.offgridchat.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Space reserved inside scrolling content for the shared floating navigation bar. */
val LocalBottomNavigationPadding = compositionLocalOf { 0.dp }

/** True when the device supports real GPU blur (RenderEffect, Android 12+). */
private val CanBlur: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Holds the recorded page layer and where that page sits on the screen. */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

private fun LayoutCoordinates?.screenOrigin(): Offset =
    this?.takeIf { it.isAttached }?.positionOnScreen()?.takeIf { it.isSpecified } ?: Offset.Zero

/**
 * Records everything this node draws into [backdrop] and still draws it to the screen normally.
 * The content must include its own opaque background, and the glass must NOT be inside it.
 */
fun Modifier.glassBackdropSource(backdrop: GlassBackdrop): Modifier = this
    .onGloballyPositioned { backdrop.coordinates = it }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * Backdrop only: place sharp foreground content in a separate layer above this composable.
 * Below Android 12 there is no blur, so the more opaque [fallbackTint] is used instead.
 */
@Composable
fun GlassBlurBackground(
    backdrop: GlassBackdrop?,
    shape: Shape,
    tint: Color,
    fallbackTint: Color,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 28.dp,
) {
    val blurLayer = rememberGraphicsLayer()
    var glassCoordinates: LayoutCoordinates? by remember {
        mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())
    }
    val blurs = CanBlur && backdrop != null

    Box(
        modifier
            .onGloballyPositioned { glassCoordinates = it }
            .clip(shape)
            .drawBehind {
                if (CanBlur && backdrop != null) {
                    val radius = blurRadius.toPx()
                    blurLayer.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                    blurLayer.record {
                        // Shift the page so the part directly behind the glass lands at (0, 0).
                        // Screen positions also line up when the glass is in a dialog's own window.
                        val shift = backdrop.coordinates.screenOrigin() - glassCoordinates.screenOrigin()
                        translate(shift.x, shift.y) { drawLayer(backdrop.layer) }
                    }
                    drawLayer(blurLayer)
                }
            }
            .background(if (blurs) tint else fallbackTint)
    )
}
