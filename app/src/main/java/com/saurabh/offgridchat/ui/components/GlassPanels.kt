package com.saurabh.offgridchat.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.byValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saurabh.offgridchat.ui.theme.LocalDarkTheme
import com.saurabh.offgridchat.ui.theme.LocalOgAccent
import com.saurabh.offgridchat.ui.theme.LocalOgColors

/**
 * Glass values for everything except the bottom navigation bar (that one is in BottomNavigation.kt).
 * Blur: kam = peeche ka content zyada saaf. Alpha: kam = zyada transparent.
 */
object GlassStyle {
    // Chat header and message input
    val BarBlur = 8.dp
    const val BarAlphaDark = 0.30f
    const val BarAlphaLight = 0.40f

    // Dialogs and bottom sheets: stronger, because they hold text that must stay readable
    val PanelBlur = 20.dp
    const val PanelAlphaDark = 0.55f
    const val PanelAlphaLight = 0.65f
}

/**
 * The whole app window, recorded for dialogs and bottom sheets only. They live in their own window.
 * Never use it for glass inside a screen: that glass is part of this recording.
 */
val LocalWindowBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/** Bevelled border and top highlight shared by every glass element. */
@Composable
fun Modifier.glassEdge(shape: Shape, radius: Dp): Modifier {
    val isDark = LocalDarkTheme.current
    val bevel = remember(isDark) {
        if (isDark) Brush.verticalGradient(
            0.00f to Color.White.copy(alpha = 0.45f),
            0.28f to Color.White.copy(alpha = 0.18f),
            0.75f to Color.White.copy(alpha = 0.06f),
            1.00f to Color.White.copy(alpha = 0.18f)
        ) else Brush.verticalGradient(
            0.00f to Color.White,
            0.25f to Color.White.copy(alpha = 0.80f),
            0.70f to Color.Black.copy(alpha = 0.08f),
            1.00f to Color.Black.copy(alpha = 0.12f)
        )
    }
    val highlight = remember(isDark) {
        val peak = Color.White.copy(alpha = if (isDark) 0.50f else 1f)
        Brush.horizontalGradient(
            0.0f to Color.Transparent,
            0.5f to peak,
            1.0f to Color.Transparent
        )
    }
    return this
        .border(1.dp, bevel, shape)
        .drawWithContent {
            drawContent()
            val inset = radius.toPx().coerceAtMost(size.width / 2f)
            drawLine(
                highlight,
                Offset(inset, 1.dp.toPx()), Offset(size.width - inset, 1.dp.toPx()),
                strokeWidth = 1.dp.toPx()
            )
        }
}

/** Glass container that really blurs what is behind it. [backdrop] must not contain this element. */
@Composable
fun GlassSurface(
    backdrop: GlassBackdrop?,
    modifier: Modifier = Modifier,
    radius: Dp = 22.dp,
    shape: Shape = RoundedCornerShape(radius),
    blurRadius: Dp = GlassStyle.BarBlur,
    alphaDark: Float = GlassStyle.BarAlphaDark,
    alphaLight: Float = GlassStyle.BarAlphaLight,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = LocalDarkTheme.current
    val tint = if (isDark) Color(0xFF14161C) else Color(0xFFF0F2F6)
    Box(modifier.clip(shape).glassEdge(shape, radius)) {
        GlassBlurBackground(
            backdrop = backdrop,
            shape = shape,
            tint = tint.copy(alpha = if (isDark) alphaDark else alphaLight),
            fallbackTint = tint.copy(alpha = 0.92f),
            modifier = Modifier.matchParentSize(),
            blurRadius = blurRadius
        )
        content()
    }
}

/** Glass replacement for AlertDialog. [content] gets the remaining height and may scroll. */
@Composable
fun GlassDialog(
    title: String,
    onDismissRequest: () -> Unit,
    dismissOnClickOutside: Boolean = true,
    buttons: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalOgColors.current
    val backdrop = LocalWindowBackdrop.current
    val currentDismiss by rememberUpdatedState(onDismissRequest)
    Dialog(
        onDismissRequest = onDismissRequest,
        // Full-screen window, so it lines up with the recorded app behind it.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(dismissOnClickOutside) {
                    if (dismissOnClickOutside) detectTapGestures { currentDismiss() }
                }
                .safeDrawingPadding()
                .imePadding()
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                backdrop,
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .pointerInput(Unit) { detectTapGestures { } }, // Taps on the panel don't dismiss it.
                radius = 28.dp,
                blurRadius = GlassStyle.PanelBlur,
                alphaDark = GlassStyle.PanelAlphaDark,
                alphaLight = GlassStyle.PanelAlphaLight
            ) {
                CompositionLocalProvider(LocalContentColor provides c.text) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Column(
                            Modifier
                                .weight(1f, fill = false)
                                .fillMaxWidth(),
                            content = content
                        )
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { buttons() }
                    }
                }
            }
        }
    }
}

/** Glass bottom sheet: opens fully, closes by swipe, back or tapping outside. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassBottomSheet(
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalOgColors.current
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val backdrop = LocalWindowBackdrop.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        containerColor = Color.Transparent,
        contentColor = c.text,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        // The handle and insets move inside, so the glass covers the whole sheet.
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        shape = shape
    ) {
        GlassSurface(
            backdrop,
            Modifier.fillMaxWidth(),
            radius = 28.dp,
            shape = shape,
            blurRadius = GlassStyle.PanelBlur,
            alphaDark = GlassStyle.PanelAlphaDark,
            alphaLight = GlassStyle.PanelAlphaLight
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(BottomSheetDefaults.modalWindowInsets)
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 12.dp)
                        .size(width = 40.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(c.textMuted.copy(alpha = 0.4f))
                )
                content()
            }
        }
    }
}

/**
 * Chat screen frame: messages scroll behind a floating glass header and input.
 * [content] must use the given padding as its scroll content padding.
 */
@Composable
fun GlassChatScaffold(
    header: @Composable (GlassBackdrop) -> Unit,
    input: @Composable (GlassBackdrop) -> Unit,
    content: @Composable BoxScope.(PaddingValues) -> Unit
) {
    val backdrop = rememberGlassBackdrop()
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { Box(Modifier.statusBarsPadding()) { header(backdrop) } },
        bottomBar = {
            Box(
                Modifier
                    .navigationBarsPadding()
                    .imePadding()
            ) { input(backdrop) }
        }
    ) { bars ->
        AuroraBackground(Modifier.glassBackdropSource(backdrop)) {
            // Messages stop at the status bar, so they never run under the clock.
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(top = statusBar)
            ) {
                content(
                    PaddingValues(
                        top = (bars.calculateTopPadding() - statusBar).coerceAtLeast(0.dp),
                        bottom = bars.calculateBottomPadding()
                    )
                )
            }
        }
    }
}

/** Round back button for glass headers. */
@Composable
fun CircleBackButton(onClick: () -> Unit) {
    val c = LocalOgColors.current
    Box(
        Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(c.fill)
            .border(1.dp, c.border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Back",
            tint = c.text,
            modifier = Modifier.size(20.dp)
        )
    }
}

/** Message input shared by direct and group chats. */
@Composable
fun GlassChatInput(
    backdrop: GlassBackdrop,
    state: TextFieldState,
    placeholder: String,
    maxLength: Int,
    canSend: Boolean,
    onSend: () -> Unit,
    enabled: Boolean = true,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.Default
) {
    val c = LocalOgColors.current
    val a = LocalOgAccent.current
    GlassSurface(
        backdrop,
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        radius = 28.dp
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BasicTextField(
                state = state,
                enabled = enabled,
                inputTransformation = InputTransformation.byValue { _, proposed -> proposed.take(maxLength) },
                lineLimits = lineLimits,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                textStyle = TextStyle(color = c.text, fontSize = 15.sp),
                cursorBrush = SolidColor(a.a1),
                decorator = { inner ->
                    if (state.text.isEmpty()) Text(placeholder, color = c.textMuted, fontSize = 15.sp)
                    inner()
                }
            )
            Box(
                Modifier
                    .size(42.dp)
                    .alpha(if (canSend) 1f else 0.45f)
                    .clip(CircleShape)
                    .background(a.gradient)
                    .clickable(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send",
                    tint = a.on,
                    modifier = Modifier
                        .size(18.dp)
                        .offset(x = 1.dp)
                )
            }
        }
    }
}
