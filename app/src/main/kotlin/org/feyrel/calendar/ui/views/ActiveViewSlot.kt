package org.feyrel.calendar.ui.views

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.invisibleToUser
import kotlinx.coroutines.delay

/**
 * Mounts a calendar view on first visit or after an optional warm-up delay and keeps its Compose slot table, pager state,
 * and scroll state warm across tab switches.
 *
 * Each visited view keeps its measured size and display list. Move the inactive layer
 * outside the clipped viewport so a tab switch can reuse both layout and drawing work.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ActiveViewSlot(
    active: Boolean,
    modifier: Modifier = Modifier,
    warmAfterMillis: Long? = null,
    content: @Composable () -> Unit,
) {
    var mounted by remember { mutableStateOf(active) }
    if (active && !mounted) mounted = true
    if (!mounted) {
        // Stagger initial composition so all three destinations never compete with first draw.
        if (warmAfterMillis != null) {
            LaunchedEffect(warmAfterMillis) {
                delay(warmAfterMillis)
                mounted = true
            }
        }
        return
    }

    val isActive = rememberUpdatedState(active)
    val accessibility = if (active) Modifier else Modifier.clearAndSetSemantics { invisibleToUser() }
    Box(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .focusProperties { canFocus = active }
            .then(accessibility)
            .graphicsLayer {
                translationX = if (isActive.value) 0f else -size.width
            },
    ) {
        content()
    }
}
