package com.filebridge.karadav.ui.threed

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 3D-стилизованная стеклянная карточка с объемным нижним основанием,
 * перспективным наклоном при нажатии и бликовым ободком.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Spatial3DCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    depth: Dp = 5.dp,
    accentColor: Color = Color(0xFF00E5FF),
    containerColor: Color = Color(0xFF0D1628).copy(alpha = 0.68f),
    isHighlighted: Boolean = false,
    tiltY: Float = 0f,
    fillMaxHeight: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val isInteractive = onClick != null || onLongClick != null
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val deviceTilt = LocalTiltParallax.current

    val pressOffset by animateDpAsState(
        targetValue = if (isInteractive && isPressed) depth * 0.72f else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cardPressOffset"
    )
    val rotX by animateFloatAsState(
        targetValue = if (isInteractive && isPressed) -3.2f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cardRotX"
    )
    val scale by animateFloatAsState(
        targetValue = if (isInteractive && isPressed) 0.985f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cardScale"
    )

    val shape = RoundedCornerShape(cornerRadius)
    val baseRimColor = if (isHighlighted) {
        accentColor.copy(alpha = 0.42f)
    } else {
        Color(0xFF030712).copy(alpha = 0.92f)
    }

    val sheenBoost = (0.06f + (deviceTilt.x * 0.04f) - (deviceTilt.y * 0.03f)).coerceIn(0.02f, 0.16f)
    val highlightBoost = (0.28f + kotlin.math.abs(deviceTilt.x) * 0.18f).coerceIn(0.22f, 0.50f)

    val specularBorder = Brush.linearGradient(
        colors = if (isHighlighted) {
            listOf(
                accentColor.copy(alpha = 0.88f),
                Color.White.copy(alpha = (0.35f + kotlin.math.abs(deviceTilt.x) * 0.2f).coerceAtMost(0.65f)),
                accentColor.copy(alpha = 0.25f)
            )
        } else {
            listOf(
                Color.White.copy(alpha = highlightBoost),
                accentColor.copy(alpha = 0.22f),
                Color.White.copy(alpha = 0.07f)
            )
        }
    )

    val topSheenBrush = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = if (isHighlighted) (sheenBoost + 0.05f) else sheenBoost),
            Color.Transparent,
            Color.Black.copy(alpha = 0.18f)
        )
    )

    val parallaxSlabX = (-deviceTilt.x * 1.8f).dp
    val parallaxSlabY = depth + (deviceTilt.y * 1.1f).dp

    Box(
        modifier = modifier.padding(bottom = depth)
    ) {
        // 3D Extruded Bottom Lip / Depth Slab with subtle tilt parallax
        Surface(
            modifier = Modifier
                .matchParentSize()
                .offset(x = parallaxSlabX, y = parallaxSlabY),
            shape = shape,
            color = baseRimColor,
            border = BorderStroke(1.dp, accentColor.copy(alpha = if (isHighlighted) 0.38f else 0.14f))
        ) {}

        // Main Top Interactive 3D Face
        val cardModifier = Modifier
            .let { if (fillMaxHeight) it.fillMaxSize() else it.fillMaxWidth() }
            .offset(y = pressOffset)
            .graphicsLayer {
                cameraDistance = 14f * density
                rotationX = rotX - deviceTilt.y * 2.2f
                rotationY = tiltY + deviceTilt.x * 2.8f
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .let { base ->
                if (isInteractive) {
                    base.combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { onClick?.invoke() },
                        onLongClick = onLongClick
                    )
                } else {
                    base
                }
            }

        Surface(
            modifier = cardModifier,
            shape = shape,
            color = containerColor,
            border = BorderStroke(1.dp, specularBorder)
        ) {
            Box(
                modifier = Modifier
                    .let { if (fillMaxHeight) it.fillMaxSize() else it.fillMaxWidth() }
                    .background(topSheenBrush),
                content = content
            )
        }
    }
}

/**
 * Объемная 3D-кнопка с фаской и физическим вдавливанием при нажатии.
 */
@Composable
fun Spatial3DButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = Color(0xFF00E5FF),
    depthColor: Color = Color(0xFF008299),
    cornerRadius: Dp = 15.dp,
    depth: Dp = 4.dp,
    height: Dp = 48.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressOffset by animateDpAsState(
        targetValue = if (enabled && isPressed) depth * 0.8f else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "btnPressOffset"
    )
    val rotX by animateFloatAsState(
        targetValue = if (enabled && isPressed) -4f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "btnRotX"
    )

    val shape = RoundedCornerShape(cornerRadius)
    val effectiveContainer = if (enabled) containerColor else containerColor.copy(alpha = 0.45f)
    val effectiveDepth = if (enabled) depthColor else depthColor.copy(alpha = 0.35f)

    Box(
        modifier = modifier
            .height(height + depth)
            .padding(bottom = depth)
    ) {
        // 3D Bottom Base
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .offset(y = depth),
            shape = shape,
            color = effectiveDepth
        ) {}

        // Top Specular Face
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .offset(y = pressOffset)
                .graphicsLayer {
                    cameraDistance = 12f * density
                    rotationX = rotX
                }
                .clip(shape)
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                ),
            shape = shape,
            color = effectiveContainer,
            border = BorderStroke(
                1.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.Transparent)
                )
            )
        ) {
            Box(
                modifier = Modifier
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.22f), Color.Transparent, Color.Black.copy(alpha = 0.14f))
                        )
                    )
                    .padding(contentPadding),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    content = content
                )
            }
        }
    }
}
