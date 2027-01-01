package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CoralPulse
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ViralAmber
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Staggered 3D perspective entrance animation for cards and sections.
 * Smoothly pitches flat from a subtle 3D angle under 300ms with spring physics.
 */
fun Modifier.studio3DEntrance(delayMillis: Int = 0): Modifier = composed {
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        revealed = true
    }
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "studio3d_entrance"
    )
    this.graphicsLayer {
        val inv = 1f - progress
        cameraDistance = 14f * density
        rotationX = inv * 14f
        translationY = inv * 28f
        scaleX = 0.96f + 0.04f * progress
        scaleY = 0.96f + 0.04f * progress
        alpha = progress.coerceIn(0f, 1f)
    }
}

/**
 * Atmospheric dark-studio background featuring slowly drifting radial light orbs
 * and a recessed 3D perspective studio grid near the lower horizon.
 */
@Composable
fun StudioAmbient3DBackground(
    modifier: Modifier = Modifier,
    showPerspectiveGrid: Boolean = true,
) {
    val transition = rememberInfiniteTransition(label = "ambient_3d_bg")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_phase"
    )
    val gridScroll by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "grid_scroll"
    )

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        val w = size.width
        val h = size.height

        // Floating CoralPulse Studio Glow Orb (Top Right)
        val orb1Center = Offset(
            x = w * (0.82f + 0.08f * cos(phase)),
            y = h * (0.14f + 0.04f * sin(phase))
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(CoralPulse.copy(alpha = 0.16f), Color.Transparent),
                center = orb1Center,
                radius = w * 0.62f
            ),
            radius = w * 0.62f,
            center = orb1Center
        )

        // Floating ElectricCyan Studio Glow Orb (Mid Left)
        val orb2Center = Offset(
            x = w * (0.16f + 0.07f * sin(phase * 0.8f)),
            y = h * (0.48f + 0.05f * cos(phase * 0.8f))
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(ElectricCyan.copy(alpha = 0.11f), Color.Transparent),
                center = orb2Center,
                radius = w * 0.56f
            ),
            radius = w * 0.56f,
            center = orb2Center
        )

        // Subtle 3D Perspective Floor Grid (receding toward horizon)
        if (showPerspectiveGrid) {
            val horizonY = h * 0.68f
            val vanishX = w * 0.5f
            val gridHeight = h - horizonY

            // Horizontal depth lines moving gently forward
            val hLines = 8
            for (i in 0 until hLines) {
                val t = ((i.toFloat() + gridScroll) / hLines.toFloat())
                // Quadratic depth spacing creates authentic 3D perspective foreshortening
                val depth = t * t
                val y = horizonY + depth * gridHeight
                val alpha = (depth * 0.14f).coerceIn(0f, 0.14f)
                drawLine(
                    color = ElectricCyan.copy(alpha = alpha),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Radiating perspective meridian lines
            val cols = 9
            for (c in -cols..cols) {
                val spreadX = vanishX + c * (w * 0.17f)
                drawLine(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, CoralPulse.copy(alpha = 0.09f)),
                        startY = horizonY,
                        endY = h
                    ),
                    start = Offset(vanishX + c * (w * 0.025f), horizonY),
                    end = Offset(spreadX, h),
                    strokeWidth = 1.dp.toPx()
                )
            }
        }
    }
}

private data class Vec3(val x: Float, val y: Float, val z: Float)

/**
 * Real-time mathematically projected 3D wireframe cube + inner neon octahedron crystal
 * rendered in Jetpack Compose Canvas with perspective foreshortening and orbiting nodes.
 */
@Composable
fun Wireframe3DStudioPrism(
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    primaryColor: Color = CoralPulse,
    secondaryColor: Color = ElectricCyan,
    accentColor: Color = ViralAmber,
    speedMultiplier: Float = 1f,
) {
    val transition = rememberInfiniteTransition(label = "prism_3d")
    val duration = (7200f / speedMultiplier.coerceIn(0.4f, 3.0f)).toInt()
    val angleY by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = duration, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "prism_rot_y"
    )
    val angleX by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.35f + (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = (duration * 1.45f).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "prism_rot_x"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "prism_pulse"
    )

    val cubeVertices = remember {
        listOf(
            Vec3(-1f, -1f, -1f), Vec3(1f, -1f, -1f),
            Vec3(1f, 1f, -1f), Vec3(-1f, 1f, -1f),
            Vec3(-1f, -1f, 1f), Vec3(1f, -1f, 1f),
            Vec3(1f, 1f, 1f), Vec3(-1f, 1f, 1f),
        )
    }
    val cubeEdges = remember {
        listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 0,
            4 to 5, 5 to 6, 6 to 7, 7 to 4,
            0 to 4, 1 to 5, 2 to 6, 3 to 7
        )
    }
    val octaVertices = remember {
        listOf(
            Vec3(0f, -0.78f, 0f), Vec3(0f, 0.78f, 0f),
            Vec3(-0.78f, 0f, 0f), Vec3(0.78f, 0f, 0f),
            Vec3(0f, 0f, -0.78f), Vec3(0f, 0f, 0.78f),
        )
    }
    val octaEdges = remember {
        listOf(
            0 to 2, 0 to 3, 0 to 4, 0 to 5,
            1 to 2, 1 to 3, 1 to 4, 1 to 5,
            2 to 4, 4 to 3, 3 to 5, 5 to 2
        )
    }

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val radius = this.size.minDimension * 0.28f * pulse
        val focal = 3.4f

        // Soft glowing studio aura behind the 3D prism
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = 0.28f), secondaryColor.copy(alpha = 0.12f), Color.Transparent),
                center = Offset(cx, cy),
                radius = this.size.minDimension * 0.52f
            ),
            radius = this.size.minDimension * 0.52f,
            center = Offset(cx, cy)
        )

        fun project(v: Vec3, rx: Float, ry: Float): Pair<Offset, Float> {
            // Rotate around Y axis
            val cosY = cos(ry)
            val sinY = sin(ry)
            val x1 = v.x * cosY - v.z * sinY
            val z1 = v.x * sinY + v.z * cosY

            // Rotate around X axis
            val cosX = cos(rx)
            val sinX = sin(rx)
            val y2 = v.y * cosX - z1 * sinX
            val z2 = v.y * sinX + z1 * cosX

            val perspective = focal / (focal + z2 + 1.8f)
            return Offset(cx + x1 * radius * perspective * 1.45f, cy + y2 * radius * perspective * 1.45f) to z2
        }

        val projectedCube = cubeVertices.map { project(it, angleX * 0.5f, angleY) }
        val projectedOcta = octaVertices.map { project(it, -angleX * 0.8f, -angleY * 1.3f) }

        // Draw outer 3D cube wireframe with depth-modulated alpha
        cubeEdges.forEach { (i, j) ->
            val (p1, z1) = projectedCube[i]
            val (p2, z2) = projectedCube[j]
            val avgDepth = ((z1 + z2) / 2f + 1.5f) / 3f
            val alpha = (1.1f - avgDepth * 0.65f).coerceIn(0.22f, 0.95f)
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(primaryColor.copy(alpha = alpha), secondaryColor.copy(alpha = alpha)),
                    start = p1,
                    end = p2
                ),
                start = p1,
                end = p2,
                strokeWidth = (1.9f * alpha).dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // Draw inner counter-rotating crystal octahedron
        octaEdges.forEach { (i, j) ->
            val (p1, z1) = projectedOcta[i]
            val (p2, z2) = projectedOcta[j]
            val avgDepth = ((z1 + z2) / 2f + 1.2f) / 2.4f
            val alpha = (1.05f - avgDepth * 0.55f).coerceIn(0.28f, 1f)
            drawLine(
                color = secondaryColor.copy(alpha = alpha),
                start = p1,
                end = p2,
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // Glowing corner vertices in front depth
        projectedCube.forEach { (pt, z) ->
            val frontFactor = ((1.2f - z) / 2.4f).coerceIn(0.25f, 1f)
            drawCircle(
                color = accentColor.copy(alpha = frontFactor * 0.95f),
                radius = (2.4f * frontFactor).dp.toPx(),
                center = pt
            )
        }
    }
}

/**
 * Dual 3D tilted orbital rings rotating smoothly around a center badge/icon.
 */
@Composable
fun Orbiting3DRingsBadge(
    modifier: Modifier = Modifier,
    size: Dp = 84.dp,
    primaryColor: Color = CoralPulse,
    secondaryColor: Color = ElectricCyan,
    content: @Composable BoxScope.() -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "orbit_3d")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_spin"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        // Ring 1 pitched in 3D space
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    cameraDistance = 12f * density
                    rotationX = 64f
                    rotationZ = spin
                }
                .border(
                    width = 1.8.dp,
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, primaryColor, Color.Transparent, secondaryColor.copy(alpha = 0.6f))
                    ),
                    shape = RoundedCornerShape(50)
                )
        )
        // Ring 2 pitched counter-angled in 3D space
        Box(
            modifier = Modifier
                .fillMaxSize(0.88f)
                .graphicsLayer {
                    cameraDistance = 12f * density
                    rotationY = 62f
                    rotationZ = -spin * 1.25f
                }
                .border(
                    width = 1.5.dp,
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, secondaryColor, Color.Transparent, ViralAmber.copy(alpha = 0.6f))
                    ),
                    shape = RoundedCornerShape(50)
                )
        )
        content()
    }
}

/**
 * Machined dark-glass studio card with luminous top rim sheen and spring 3D press tilt.
 */
@Composable
fun Interactive3DStudioCard(
    modifier: Modifier = Modifier,
    accentGlow: Color = CoralPulse,
    cornerRadius: Dp = 22.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.982f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "card_scale"
    )
    val tiltX by animateFloatAsState(
        targetValue = if (isPressed) 3.2f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "card_tilt"
    )

    val shape = RoundedCornerShape(cornerRadius)
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            accentGlow.copy(alpha = 0.36f),
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            ElectricCyan.copy(alpha = 0.16f),
        )
    )

    Surface(
        color = ObsidianSurface.copy(alpha = 0.92f),
        shape = shape,
        border = BorderStroke(1.dp, borderBrush),
        tonalElevation = 2.dp,
        shadowElevation = 8.dp,
        modifier = modifier
            .graphicsLayer {
                cameraDistance = 14f * density
                scaleX = scale
                scaleY = scale
                rotationX = tiltX
            }
            .clip(shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(color = accentGlow),
                        onClick = onClick
                    )
                } else Modifier
            )
            .drawBehind {
                // Subtle top inner glass specular sheen
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.White.copy(alpha = 0.045f), Color.Transparent),
                        startY = 0f,
                        endY = size.height * 0.32f
                    )
                )
            }
    ) {
        content()
    }
}

/**
 * Interactive 3D Showcase container for the Vertical/4:5/1:1 Video Preview Stage.
 * Supports smooth user drag-to-tilt in 3D space (with spring snapback) plus an optional
 * continuous 3D floating studio showcase mode!
 */
@Composable
fun Interactive3DShowcaseStage(
    showcaseFloatEnabled: Boolean,
    rimColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    var dragRotX by remember { mutableFloatStateOf(0f) }
    var dragRotY by remember { mutableFloatStateOf(0f) }

    val transition = rememberInfiniteTransition(label = "stage_3d_float")
    val autoY by transition.animateFloat(
        initialValue = -7f,
        targetValue = 7f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "auto_rot_y"
    )
    val autoX by transition.animateFloat(
        initialValue = 3.5f,
        targetValue = -3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "auto_rot_x"
    )

    val animRotX by animateFloatAsState(
        targetValue = if (showcaseFloatEnabled) autoX + dragRotX else dragRotX,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "stage_rx"
    )
    val animRotY by animateFloatAsState(
        targetValue = if (showcaseFloatEnabled) autoY + dragRotY else dragRotY,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "stage_ry"
    )

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = {
                        dragRotX = 0f
                        dragRotY = 0f
                    },
                    onDragCancel = {
                        dragRotX = 0f
                        dragRotY = 0f
                    }
                ) { change, dragAmount ->
                    change.consume()
                    dragRotY = (dragRotY + dragAmount.x * 0.08f).coerceIn(-16f, 16f)
                    dragRotX = (dragRotX - dragAmount.y * 0.08f).coerceIn(-14f, 14f)
                }
            }
            .graphicsLayer {
                cameraDistance = 14f * density
                rotationX = animRotX
                rotationY = animRotY
                shadowElevation = 24f
                shape = RoundedCornerShape(26.dp)
            }
            .border(
                width = 1.5.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        rimColor.copy(alpha = 0.72f),
                        Color.White.copy(alpha = 0.16f),
                        ElectricCyan.copy(alpha = 0.55f),
                    )
                ),
                shape = RoundedCornerShape(26.dp)
            )
            .clip(RoundedCornerShape(26.dp)),
        content = content
    )
}

/**
 * Signature 3D gradient CTA button with animated light shimmer sweep & tactile 3D press depth.
 */
@Composable
fun Studio3DShimmerButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 58.dp,
    cornerRadius: Dp = 18.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "btn_3d_scale"
    )
    val rotX by animateFloatAsState(
        targetValue = if (isPressed && enabled) 5f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "btn_3d_rot"
    )

    val shimmerTransition = rememberInfiniteTransition(label = "btn_shimmer")
    val shimmerX by shimmerTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_offset"
    )

    val shape = RoundedCornerShape(cornerRadius)
    val bgBrush = if (enabled) {
        Brush.horizontalGradient(listOf(CoralPulse, Color(0xFFFF7A3D), Color(0xFFFF4D6D)))
    } else {
        Brush.horizontalGradient(
            listOf(
                MaterialTheme.colorScheme.surfaceVariant,
                MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer {
                cameraDistance = 12f * density
                scaleX = scale
                scaleY = scale
                rotationX = rotX
            }
            .clip(shape)
            .background(bgBrush)
            .then(
                if (enabled) {
                    Modifier.drawWithContent {
                        drawContent()
                        val sweepW = size.width * 0.34f
                        val startX = shimmerX * size.width
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.22f),
                                    Color.Transparent
                                ),
                                start = Offset(startX - sweepW, 0f),
                                end = Offset(startX + sweepW, size.height)
                            )
                        )
                    }
                } else Modifier
            )
            .border(
                width = 1.dp,
                color = if (enabled) Color.White.copy(alpha = 0.24f) else MaterialTheme.colorScheme.outlineVariant,
                shape = shape
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(color = Color.White),
                onClick = onClick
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

/**
 * Animated 3D Face-Lock Radar Reticle + Pan Vector indicator for ClipPreviewScreen.
 */
@Composable
fun Studio3DFaceRadarOverlay(
    focusX: Float,
    focusY: Float,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "face_radar")
    val pulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "radar_pulse"
    )
    val scanAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_angle"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width * focusX.coerceIn(0.2f, 0.8f)
        val cy = size.height * focusY.coerceIn(0.2f, 0.65f)
        val boxHalf = size.width * 0.21f * pulse
        val corner = 20.dp.toPx()
        val stroke = 2.4.dp.toPx()

        // Outer soft glowing 3D radar ring
        drawCircle(
            color = ElectricCyan.copy(alpha = 0.22f),
            radius = boxHalf * 1.18f,
            center = Offset(cx, cy),
            style = Stroke(width = 1.2.dp.toPx())
        )

        // Orbiting radar blip dot
        val rad = Math.toRadians(scanAngle.toDouble())
        val blipX = cx + cos(rad).toFloat() * boxHalf * 1.18f
        val blipY = cy + sin(rad).toFloat() * boxHalf * 1.18f
        drawCircle(
            color = ElectricCyan,
            radius = 3.2.dp.toPx(),
            center = Offset(blipX, blipY)
        )

        // Precision corner brackets
        val corners = listOf(
            Offset(cx - boxHalf, cy - boxHalf) to Offset(cx - boxHalf + corner, cy - boxHalf),
            Offset(cx - boxHalf, cy - boxHalf) to Offset(cx - boxHalf, cy - boxHalf + corner),
            Offset(cx + boxHalf, cy - boxHalf) to Offset(cx + boxHalf - corner, cy - boxHalf),
            Offset(cx + boxHalf, cy - boxHalf) to Offset(cx + boxHalf, cy - boxHalf + corner),
            Offset(cx - boxHalf, cy + boxHalf) to Offset(cx - boxHalf + corner, cy + boxHalf),
            Offset(cx - boxHalf, cy + boxHalf) to Offset(cx - boxHalf, cy + boxHalf - corner),
            Offset(cx + boxHalf, cy + boxHalf) to Offset(cx + boxHalf - corner, cy + boxHalf),
            Offset(cx + boxHalf, cy + boxHalf) to Offset(cx + boxHalf, cy + boxHalf - corner),
        )
        corners.forEach { (start, end) ->
            drawLine(
                color = ElectricCyan,
                start = start,
                end = end,
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }

        // Crosshair center dot
        drawCircle(
            color = CoralPulse.copy(alpha = 0.9f),
            radius = 2.8.dp.toPx(),
            center = Offset(cx, cy)
        )

        // Bottom subtle horizontal pan track rail
        val railY = size.height * 0.12f
        val railStart = size.width * 0.2f
        val railEnd = size.width * 0.8f
        val indicatorPath = Path().apply {
            moveTo(railStart, railY)
            lineTo(railEnd, railY)
        }
        drawPath(
            path = indicatorPath,
            color = Color.White.copy(alpha = 0.22f),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
        )
        val railDotX = railStart + (railEnd - railStart) * ((focusX - 0.15f) / 0.7f).coerceIn(0f, 1f)
        drawCircle(
            color = ElectricCyan,
            radius = 3.5.dp.toPx(),
            center = Offset(railDotX, railY)
        )
    }
}
