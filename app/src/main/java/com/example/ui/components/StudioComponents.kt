package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioOnPrimary
import com.example.ui.theme.StudioPurpleEnd
import com.example.ui.theme.StudioPurpleStart
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Brand S+Play logo mark used in header, splash screen, and video watermarks. */
@Composable
fun SalmanLogoMark(
    size: Dp = 40.dp,
    cornerRadius: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_salman_logo_1798800463728) else null
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(listOf(StudioPurpleStart, StudioPurpleEnd)),
                shape = RoundedCornerShape(cornerRadius)
            ),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = R.drawable.img_salman_logo_1798800463728,
            contentDescription = "Salman AI Video Studio Logo",
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        )
    }
}

/** Brand STV badge used in headers, splash hero, and watermark overlays. */
@Composable
fun StvBrandBadge(
    label: String = "STV",
    primaryColor: Color = StudioNeon,
    accentColor: Color = StudioAccent,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val brush = Brush.linearGradient(listOf(primaryColor.copy(alpha = 0.25f), accentColor.copy(alpha = 0.22f)))
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 6.dp else 10.dp))
            .background(brush)
            .border(1.dp, primaryColor.copy(alpha = 0.75f), RoundedCornerShape(if (compact) 6.dp else 10.dp))
            .padding(horizontal = if (compact) 7.dp else 11.dp, vertical = if (compact) 3.dp else 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = SpaceGroteskFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = if (compact) 11.sp else 13.sp,
            letterSpacing = 1.4.sp,
            color = StudioTextPrimary,
            maxLines = 1
        )
    }
}

@Composable
fun NeonActionButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val bgBrush = if (enabled) {
        Brush.horizontalGradient(listOf(StudioPurpleStart, StudioPurpleEnd))
    } else {
        Brush.horizontalGradient(listOf(StudioSurface, StudioSurface))
    }
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgBrush)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) StudioOnPrimary else StudioTextSecondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) StudioOnPrimary else StudioTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun StudioChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = StudioNeon
) {
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        color = if (selected) accent else StudioSurface,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else StudioBorder
        )
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color.White else StudioTextPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
fun StudioSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    valueText: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
            Text(
                text = valueText,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                color = StudioNeon
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = StudioNeon,
                activeTrackColor = StudioNeon,
                inactiveTrackColor = StudioBorder
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Custom Star Mask Shape for preview compositor. */
class StarMaskShape(private val points: Int = 5) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outerR = minOf(cx, cy) * 0.96f
        val innerR = outerR * 0.44f
        val total = points * 2
        for (i in 0 until total) {
            val angle = (PI / points * i) - PI / 2.0
            val r = if (i % 2 == 0) outerR else innerR
            val x = cx + (cos(angle) * r).toFloat()
            val y = cy + (sin(angle) * r).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

/** Custom Heart Mask Shape for preview compositor. */
object HeartMaskShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val w = size.width
        val h = size.height
        path.moveTo(w / 2f, h * 0.88f)
        path.cubicTo(w * 0.08f, h * 0.62f, w * 0.04f, h * 0.22f, w * 0.30f, h * 0.16f)
        path.cubicTo(w * 0.42f, h * 0.13f, w * 0.49f, h * 0.24f, w / 2f, h * 0.31f)
        path.cubicTo(w * 0.51f, h * 0.24f, w * 0.58f, h * 0.13f, w * 0.70f, h * 0.16f)
        path.cubicTo(w * 0.96f, h * 0.22f, w * 0.92f, h * 0.62f, w / 2f, h * 0.88f)
        path.close()
        return Outline.Generic(path)
    }
}
