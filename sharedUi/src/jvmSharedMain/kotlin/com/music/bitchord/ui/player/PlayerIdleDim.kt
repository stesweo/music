package com.music.bitchord.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/**
 * Dims the player to near-black after a while without a touch, and lets the host
 * drop the screen's refresh rate while it is dimmed. On an OLED panel the black
 * pixels are free, and a 30 Hz screen asks the GPU for half the frames.
 */
internal class IdleDimState(private val dimAlpha: State<Float>) {
    var idle by mutableStateOf(false)
    private var lastTouch = 0L

    val alpha: Float get() = dimAlpha.value

    fun touch(now: Long) {
        lastTouch = now
        if (idle) idle = false
    }

    internal fun check(now: Long) {
        idle = now - lastTouch >= IDLE_AFTER_MS
    }
}

private const val IDLE_AFTER_MS = 20_000L
private const val DIM_ALPHA = 0.9f

@Composable
internal fun rememberIdleDim(enabled: Boolean, playing: Boolean): IdleDimState {
    var target by remember { mutableStateOf(0f) }
    val animated = animateFloatAsState(target, tween(1_200), label = "idleDim")
    val state = remember { IdleDimState(animated) }
    val active = enabled && playing
    LaunchedEffect(active) {
        state.idle = false
        target = 0f
        if (!active) return@LaunchedEffect
        state.touch(System.currentTimeMillis())
        while (true) {
            delay(1_000)
            state.check(System.currentTimeMillis())
            target = if (state.idle) DIM_ALPHA else 0f
        }
    }
    LaunchedEffect(state.idle) {
        if (!state.idle) target = 0f
        PlayerPlatform.host.settings.setPlayerIdle(state.idle)
    }
    DisposableEffect(Unit) {
        onDispose { PlayerPlatform.host.settings.setPlayerIdle(false) }
    }
    return state
}

/** Watches every touch without consuming it, and draws the dim over the content. */
internal fun Modifier.idleDim(state: IdleDimState): Modifier = this
    .pointerInput(state) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                state.touch(System.currentTimeMillis())
            }
        }
    }
    .drawWithContent {
        drawContent()
        val a = state.alpha
        if (a > 0.001f) drawRect(Color.Black.copy(alpha = a))
    }
