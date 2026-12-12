package com.velodeck.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.velodeck.app.R
import com.velodeck.app.ui.theme.VeloColors

@Composable
fun VeloBackdrop(
    modifier: Modifier = Modifier,
    accent: Color = VeloColors.Cyan,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.fillMaxSize().veloScreenBackground(accent)
    ) {
        content()
    }
}

fun Modifier.veloScreenBackground(accent: Color = VeloColors.Cyan): Modifier =
    this.drawBehind {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(VeloColors.CanvasDeep, VeloColors.Canvas)
            )
        )
        val glowRadius = size.maxDimension * 0.68f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.11f), Color.Transparent),
                center = Offset(size.width * 0.5f, 0f),
                radius = glowRadius
            ),
            radius = glowRadius,
            center = Offset(size.width * 0.5f, 0f)
        )
    }

@Composable
fun VeloBrandBadge(
    modifier: Modifier = Modifier,
    size: Dp = 42.dp
) {
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(12.dp),
        color = VeloColors.CanvasDeep,
        border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.42f))
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_velodeck_mark),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun VeloGlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    accent: Color? = null,
    cornerRadius: Dp = 20.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val border = BorderStroke(1.dp, accent?.copy(alpha = 0.36f) ?: VeloColors.BorderStrong)
    val cardGradient = Brush.verticalGradient(
        colors = listOf(VeloColors.SurfaceTop, VeloColors.SurfaceBottom)
    )

    if (onClick != null) {
        val interactionSource = remember { MutableInteractionSource() }
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed && enabled) 0.975f else 1f,
            animationSpec = tween(durationMillis = 120),
            label = "card_press"
        )
        Surface(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            shape = shape,
            color = Color.Transparent,
            contentColor = VeloColors.TextPrimary,
            border = border,
            modifier = modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
        ) {
            VeloCardInner(cardGradient = cardGradient, accent = accent, content = content)
        }
    } else {
        Surface(
            shape = shape,
            color = Color.Transparent,
            contentColor = VeloColors.TextPrimary,
            border = border,
            modifier = modifier
        ) {
            VeloCardInner(cardGradient = cardGradient, accent = accent, content = content)
        }
    }
}

@Composable
private fun VeloCardInner(
    cardGradient: Brush,
    accent: Color?,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = Modifier.background(cardGradient)) {
        if (accent != null) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.13f), Color.Transparent),
                        center = Offset(0f, 0f),
                        radius = size.maxDimension * 0.72f
                    ),
                    radius = size.maxDimension * 0.72f,
                    center = Offset(0f, 0f)
                )
            }
        }
        content()
    }
}

@Composable
fun VeloScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            onClick = onBack,
            shape = RoundedCornerShape(13.dp),
            color = VeloColors.Elevated,
            border = BorderStroke(1.dp, VeloColors.BorderStrong),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = VeloColors.TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = trailing
        )
    }
}

@Composable
fun VeloVirtualPadToggle(
    connected: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = { onToggle(!connected) },
        shape = RoundedCornerShape(12.dp),
        color = if (connected) VeloColors.EmeraldMuted else VeloColors.CrimsonMuted,
        border = BorderStroke(1.dp, if (connected) VeloColors.Emerald else VeloColors.Crimson),
        modifier = modifier.size(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (connected) Icons.Rounded.LinkOff else Icons.Rounded.Link,
                contentDescription = if (connected) {
                    "Disconnect virtual controller"
                } else {
                    "Connect virtual controller"
                },
                tint = if (connected) VeloColors.Emerald else VeloColors.Crimson,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun VeloStatusPill(
    text: String,
    dotColor: Color,
    pulsing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "status_pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_scale"
    )
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_alpha"
    )

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = VeloColors.SurfaceTop,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.42f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .graphicsLayer {
                        if (pulsing) {
                            scaleX = pulseScale
                            scaleY = pulseScale
                            alpha = pulseAlpha
                        }
                    }
                    .background(dotColor, CircleShape)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
fun VeloSectionLabel(
    title: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(VeloColors.Border)
        )
    }
}

@Composable
fun VeloActionToast(
    message: String?,
    accent: Color = VeloColors.Cyan,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
        exit = fadeOut(tween(180)),
        modifier = modifier
    ) {
        Surface(
            shape = CircleShape,
            color = VeloColors.Glass,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.65f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = VeloColors.TextPrimary
                )
            }
        }
    }
}
