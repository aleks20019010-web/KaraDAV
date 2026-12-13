package com.filebridge.karadav.ui.threed

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filebridge.karadav.data.LocalItem
import com.filebridge.karadav.data.WebDavItem
import kotlin.math.roundToInt

sealed class DragPayload {
    abstract val displayName: String
    abstract val isDirectory: Boolean

    data class Local(val item: LocalItem) : DragPayload() {
        override val displayName: String get() = item.name
        override val isDirectory: Boolean get() = item.isDirectory
    }

    data class Remote(val item: WebDavItem) : DragPayload() {
        override val displayName: String get() = item.name
        override val isDirectory: Boolean get() = item.isCollection
    }
}

enum class DropTargetKind {
    PC_PANEL,
    PHONE_PANEL,
    PC_FOLDER,
    PHONE_FOLDER,
    PC_PARENT,
    PHONE_PARENT
}

data class DropZoneRegistration(
    val id: String,
    val kind: DropTargetKind,
    val label: String,
    val boundsInRoot: Rect,
    val localItem: LocalItem? = null,
    val webDavItem: WebDavItem? = null
)

@Stable
class DragDropState {
    var activePayload by mutableStateOf<DragPayload?>(null)
        private set

    var pointerInRoot by mutableStateOf(Offset.Zero)
        private set

    var dragTiltY by mutableFloatStateOf(0f)
        private set

    var rootOriginInRoot by mutableStateOf(Offset.Zero)

    val dropZones = mutableStateMapOf<String, DropZoneRegistration>()

    val isDragging: Boolean
        get() = activePayload != null

    fun registerZone(registration: DropZoneRegistration) {
        dropZones[registration.id] = registration
    }

    fun unregisterZone(id: String) {
        dropZones.remove(id)
    }

    fun startDrag(payload: DragPayload, startInRoot: Offset) {
        activePayload = payload
        pointerInRoot = startInRoot
        dragTiltY = 0f
    }

    fun updateDrag(newPointerInRoot: Offset, deltaX: Float) {
        pointerInRoot = newPointerInRoot
        dragTiltY = (dragTiltY * 0.72f + (deltaX * 0.45f)).coerceIn(-16f, 16f)
    }

    fun endDrag() {
        activePayload = null
        dragTiltY = 0f
    }

    fun isTargetValid(payload: DragPayload, zone: DropZoneRegistration): Boolean {
        if (!zone.boundsInRoot.contains(pointerInRoot)) return false
        return when (payload) {
            is DragPayload.Local -> when (zone.kind) {
                DropTargetKind.PC_PANEL, DropTargetKind.PC_FOLDER -> true
                DropTargetKind.PHONE_FOLDER -> zone.localItem != null && zone.localItem.id != payload.item.id
                DropTargetKind.PHONE_PARENT -> true
                DropTargetKind.PHONE_PANEL, DropTargetKind.PC_PARENT -> false
            }
            is DragPayload.Remote -> when (zone.kind) {
                DropTargetKind.PHONE_PANEL, DropTargetKind.PHONE_FOLDER -> true
                DropTargetKind.PC_FOLDER -> zone.webDavItem != null &&
                    zone.webDavItem.relativePath.trimEnd('/') != payload.item.relativePath.trimEnd('/')
                DropTargetKind.PC_PARENT -> true
                DropTargetKind.PC_PANEL, DropTargetKind.PHONE_PARENT -> false
            }
        }
    }

    fun findHoveredTarget(): DropZoneRegistration? {
        val payload = activePayload ?: return null
        val candidates = dropZones.values.filter { isTargetValid(payload, it) }
        if (candidates.isEmpty()) return null
        return candidates.minByOrNull { zone ->
            when (zone.kind) {
                DropTargetKind.PC_FOLDER,
                DropTargetKind.PHONE_FOLDER,
                DropTargetKind.PC_PARENT,
                DropTargetKind.PHONE_PARENT -> 0
                DropTargetKind.PC_PANEL,
                DropTargetKind.PHONE_PANEL -> 1
            }
        }
    }

    fun isZoneHovered(id: String): Boolean {
        return findHoveredTarget()?.id == id
    }

    fun describeAction(payload: DragPayload, target: DropZoneRegistration?): Pair<String, Color> {
        if (target == null) {
            return "Перетащите на папку или панель" to Color(0xFF9FB4CC)
        }
        return when (payload) {
            is DragPayload.Local -> when (target.kind) {
                DropTargetKind.PC_PANEL, DropTargetKind.PC_FOLDER ->
                    "↑ Отправить в «${target.label}»" to Color(0xFF00E676)
                DropTargetKind.PHONE_FOLDER, DropTargetKind.PHONE_PARENT ->
                    "⇄ Переместить в «${target.label}»" to Color(0xFFFFCA28)
                else -> "Отпустите" to Color(0xFF00E5FF)
            }
            is DragPayload.Remote -> when (target.kind) {
                DropTargetKind.PHONE_PANEL, DropTargetKind.PHONE_FOLDER ->
                    "↓ Скачать в «${target.label}»" to Color(0xFF00E5FF)
                DropTargetKind.PC_FOLDER, DropTargetKind.PC_PARENT ->
                    "⇄ Переместить в «${target.label}»" to Color(0xFFFFCA28)
                else -> "Отпустите" to Color(0xFF00E5FF)
            }
        }
    }
}

@Composable
fun rememberDragDropState(): DragDropState = remember { DragDropState() }

fun Modifier.dropZoneTarget(
    state: DragDropState,
    id: String,
    kind: DropTargetKind,
    label: String,
    enabled: Boolean = true,
    localItem: LocalItem? = null,
    webDavItem: WebDavItem? = null
): Modifier = composed {
    DisposableEffect(id, enabled) {
        onDispose {
            state.unregisterZone(id)
        }
    }

    if (!enabled) return@composed this

    onGloballyPositioned { coords ->
        if (coords.isAttached) {
            state.registerZone(
                DropZoneRegistration(
                    id = id,
                    kind = kind,
                    label = label,
                    boundsInRoot = coords.boundsInRoot(),
                    localItem = localItem,
                    webDavItem = webDavItem
                )
            )
        }
    }
}

fun Modifier.dragHandleSource(
    state: DragDropState,
    payloadKey: Any,
    payloadProvider: () -> DragPayload,
    onDrop: (DragPayload, DropZoneRegistration) -> Unit,
    afterLongPress: Boolean = false
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val latestPayloadProvider by rememberUpdatedState(payloadProvider)
    val latestOnDrop by rememberUpdatedState(onDrop)
    var itemCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    this
        .onGloballyPositioned { itemCoords = it }
        .pointerInput(payloadKey, afterLongPress) {
            if (afterLongPress) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { localOffset ->
                        val coords = itemCoords
                        val startInRoot = if (coords != null && coords.isAttached) {
                            coords.localToRoot(localOffset)
                        } else {
                            localOffset
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        state.startDrag(latestPayloadProvider(), startInRoot)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val coords = itemCoords
                        val nextInRoot = if (coords != null && coords.isAttached) {
                            coords.localToRoot(change.position)
                        } else {
                            state.pointerInRoot + dragAmount
                        }
                        state.updateDrag(nextInRoot, dragAmount.x)
                    },
                    onDragEnd = {
                        val active = state.activePayload
                        val target = state.findHoveredTarget()
                        state.endDrag()
                        if (active != null && target != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnDrop(active, target)
                        }
                    },
                    onDragCancel = {
                        state.endDrag()
                    }
                )
            } else {
                detectDragGestures(
                    onDragStart = { localOffset ->
                        val coords = itemCoords
                        val startInRoot = if (coords != null && coords.isAttached) {
                            coords.localToRoot(localOffset)
                        } else {
                            localOffset
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        state.startDrag(latestPayloadProvider(), startInRoot)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val coords = itemCoords
                        val nextInRoot = if (coords != null && coords.isAttached) {
                            coords.localToRoot(change.position)
                        } else {
                            state.pointerInRoot + dragAmount
                        }
                        state.updateDrag(nextInRoot, dragAmount.x)
                    },
                    onDragEnd = {
                        val active = state.activePayload
                        val target = state.findHoveredTarget()
                        state.endDrag()
                        if (active != null && target != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnDrop(active, target)
                        }
                    },
                    onDragCancel = {
                        state.endDrag()
                    }
                )
            }
        }
}

@Composable
fun DragGhostOverlay(state: DragDropState) {
    val payload = state.activePayload ?: return
    val target = state.findHoveredTarget()
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(target?.id) {
        if (target != null) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val (actionText, actionColor) = state.describeAction(payload, target)
    val localDensity = LocalDensity.current
    val xShiftPx = with(localDensity) { 105.dp.roundToPx() }
    val yShiftPx = with(localDensity) { 78.dp.roundToPx() }
    val relX = (state.pointerInRoot.x - state.rootOriginInRoot.x).roundToInt()
    val relY = (state.pointerInRoot.y - state.rootOriginInRoot.y).roundToInt()

    Box(modifier = Modifier.fillMaxSize()) {
        Spatial3DCard(
            modifier = Modifier
                .widthIn(min = 185.dp, max = 270.dp)
                .offset { IntOffset((relX - xShiftPx).coerceAtLeast(16), (relY - yShiftPx).coerceAtLeast(24)) }
                .graphicsLayer {
                    cameraDistance = 12f * density
                    rotationX = -8f
                    rotationY = state.dragTiltY
                    scaleX = 1.04f
                    scaleY = 1.04f
                },
            cornerRadius = 18.dp,
            depth = 7.dp,
            accentColor = actionColor,
            containerColor = Color(0xFF0A1426).copy(alpha = 0.92f),
            isHighlighted = true
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val typeVisual = resolveFileTypeVisual(payload.displayName, payload.isDirectory)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = typeVisual.color.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, typeVisual.color.copy(alpha = 0.65f))
                ) {
                    Icon(
                        imageVector = typeVisual.icon,
                        contentDescription = null,
                        tint = typeVisual.color,
                        modifier = Modifier
                            .padding(7.dp)
                            .size(22.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = payload.displayName,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = actionText,
                        color = actionColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
