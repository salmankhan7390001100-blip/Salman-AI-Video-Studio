package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioPurpleEnd
import com.example.ui.theme.StudioPurpleStart
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import kotlinx.coroutines.delay

/**
 * Branded splash screen overlay showing the S+Play purple gradient logo
 * and "Salman AI Video Studio" on dark #0F0F1A background.
 */
@Composable
fun SalmanSplashOverlay(
    visible: Boolean,
    onFinished: () -> Unit
) {
    val scale = remember { Animatable(0.75f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        alpha.animateTo(1f, animationSpec = tween(420, easing = FastOutSlowInEasing))
        scale.animateTo(1f, animationSpec = tween(520, easing = FastOutSlowInEasing))
        delay(650L)
        onFinished()
    }

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(animationSpec = tween(350))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF0F0F1A),
                            Color(0xFF16112B),
                            StudioBg
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            // Soft purple ambient glow behind logo
            Box(
                modifier = Modifier
                    .size(210.dp)
                    .scale(scale.value)
                    .background(
                        Brush.radialGradient(
                            listOf(
                                StudioPurpleStart.copy(alpha = 0.35f),
                                StudioPurpleEnd.copy(alpha = 0.14f),
                                Color.Transparent
                            )
                        ),
                        shape = CircleShape
                    )
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .scale(scale.value)
                    .alpha(alpha.value)
            ) {
                SalmanLogoMark(size = 96.dp, cornerRadius = 24.dp)
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "Salman AI Video Studio",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    color = StudioTextPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "AI ویڈیو، آواز اور پروفیشنل ایڈیٹر",
                    fontSize = 13.sp,
                    color = StudioTextSecondary
                )
            }
        }
    }
}
