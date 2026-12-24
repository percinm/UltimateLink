package org.percin.ultimatelink.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * UltimateLink görünümü: sis grisi zemin, lacivert mürekkep, tek ana renk petrol mavisi.
 * Mercan yalnızca bağlantıyı kesme ve hata için kullanılır; başka yerde vurgu rengi yoktur.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF0F5C6E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E8EC),
    onPrimaryContainer = Color(0xFF07313A),
    secondary = Color(0xFF4A5A70),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E5EC),
    onSecondaryContainer = Color(0xFF1B2433),
    error = Color(0xFFC8402C),
    onError = Color.White,
    errorContainer = Color(0xFFF8DAD4),
    onErrorContainer = Color(0xFF4A130A),
    background = Color(0xFFEDEFF3),
    onBackground = Color(0xFF1B2433),
    surface = Color(0xFFF8F9FB),
    onSurface = Color(0xFF1B2433),
    surfaceVariant = Color(0xFFE1E5EB),
    onSurfaceVariant = Color(0xFF4A5565),
    outline = Color(0xFF7B8696),
    outlineVariant = Color(0xFFC9CFD8),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6CC4D2),
    onPrimary = Color(0xFF00252C),
    primaryContainer = Color(0xFF1B4A55),
    onPrimaryContainer = Color(0xFFD3F0F5),
    secondary = Color(0xFFB4C0D2),
    onSecondary = Color(0xFF1B2433),
    secondaryContainer = Color(0xFF2E3A4D),
    onSecondaryContainer = Color(0xFFE0E5EC),
    error = Color(0xFFFF8A75),
    onError = Color(0xFF4A130A),
    errorContainer = Color(0xFF6B2316),
    onErrorContainer = Color(0xFFF8DAD4),
    background = Color(0xFF121821),
    onBackground = Color(0xFFE6EAF0),
    surface = Color(0xFF1A212C),
    onSurface = Color(0xFFE6EAF0),
    surfaceVariant = Color(0xFF2A3342),
    onSurfaceVariant = Color(0xFFB4BDCB),
    outline = Color(0xFF7F8A9B),
    outlineVariant = Color(0xFF3A4457),
)

private val base = Typography()

private val AppTypography = base.copy(
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
    bodySmall = base.bodySmall.copy(lineHeight = 18.sp),
)

/** Küçük öğeler az, büyük yüzeyler çok yuvarlak: yarıçap hiyerarşiyi gösterir. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun UltimateLinkTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

/** PIN'in bir hücreye bir rakam olarak gösterimi; üçlü gruplar arasında boşluk bırakır. */
internal val PinDigitStyle = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 30.sp)
