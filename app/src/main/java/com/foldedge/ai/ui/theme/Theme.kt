package com.foldedge.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object FoldEdgeColors {
    val Obsidian = Color(0xFF0B0F14)
    val SurfaceDark = Color(0xFF121821)
    val SurfaceElevated = Color(0xFF1A222F)
    val SurfaceCard = Color(0xFF202A3A)
    val BorderSubtle = Color(0xFF2B374B)

    val NpuCyan = Color(0xFF22D3EE)
    val GpuViolet = Color(0xFFA78BFA)
    val CpuAmber = Color(0xFFFBBF24)
    val SafeGreen = Color(0xFF34D399)
    val WarnOrange = Color(0xFFFB923C)
    val DangerRed = Color(0xFFF87171)

    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
}

private val FoldEdgeDarkScheme = darkColorScheme(
    primary = FoldEdgeColors.NpuCyan,
    onPrimary = Color(0xFF041C24),
    primaryContainer = Color(0xFF0E3A4A),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = FoldEdgeColors.GpuViolet,
    onSecondary = Color(0xFF1E1038),
    secondaryContainer = Color(0xFF312257),
    onSecondaryContainer = Color(0xFFEDE9FE),
    tertiary = FoldEdgeColors.SafeGreen,
    background = FoldEdgeColors.Obsidian,
    onBackground = FoldEdgeColors.TextPrimary,
    surface = FoldEdgeColors.SurfaceDark,
    onSurface = FoldEdgeColors.TextPrimary,
    surfaceVariant = FoldEdgeColors.SurfaceElevated,
    onSurfaceVariant = FoldEdgeColors.TextSecondary,
    outline = FoldEdgeColors.BorderSubtle,
    error = FoldEdgeColors.DangerRed
)

private val FoldEdgeTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
)

@Composable
fun FoldEdgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FoldEdgeDarkScheme,
        typography = FoldEdgeTypography,
        content = content
    )
}
