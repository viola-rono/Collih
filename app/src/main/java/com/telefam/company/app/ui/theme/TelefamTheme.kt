package com.telefam.company.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telefam.company.app.R

val InterFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium),
    Font(R.font.inter, FontWeight.SemiBold),
    Font(R.font.inter, FontWeight.Bold)
)

@Immutable
data class TelefamTokens(
    val crimsonPrimary: Color,
    val crimsonDeep: Color,
    val crimsonGlow: Color,
    val authCanvasTop: Color,
    val authCanvasBottom: Color,
    val authCard: Color,
    val authCardBorder: Color,
    val inputSurface: Color,
    val inputBorder: Color,
    val subtleInk: Color,
    val dividerLine: Color,
    val homeBackground: Color,
    val homeCard: Color,
    val homeCardBorder: Color,
    val iconChipSurface: Color,
    val navBarSurface: Color,
    val navBarBorder: Color,
    val watermarkPlane: Color,
    val friendsGreen: Color
)

private val LightTokens = TelefamTokens(
    crimsonPrimary = Color(0xFFD90416),
    crimsonDeep = Color(0xFFA8000E),
    crimsonGlow = Color(0xFFFCE3E6),
    authCanvasTop = Color(0xFFFFFFFF),
    authCanvasBottom = Color(0xFFFDF0F2),
    authCard = Color(0xFFFFFFFF),
    authCardBorder = Color(0xFFEEE8EA),
    inputSurface = Color(0xFFF9FAFB),
    inputBorder = Color(0xFFDADCE2),
    subtleInk = Color(0xFF6B7280),
    dividerLine = Color(0xFFDCDDE2),
    homeBackground = Color(0xFFF7F7F9),
    homeCard = Color(0xFFFFFFFF),
    homeCardBorder = Color(0xFFE7E8EC),
    iconChipSurface = Color(0xFFECEEF2),
    navBarSurface = Color(0xFFFFFFFF),
    navBarBorder = Color(0xFFE5E7EB),
    watermarkPlane = Color(0xFFF7CCD1),
    friendsGreen = Color(0xFF1EA853)
)

private val DarkTokens = TelefamTokens(
    crimsonPrimary = Color(0xFFE61022),
    crimsonDeep = Color(0xFF9E000D),
    crimsonGlow = Color(0xFF2B0B0F),
    authCanvasTop = Color(0xFF0A0A0C),
    authCanvasBottom = Color(0xFF15080B),
    authCard = Color(0xFF16161B),
    authCardBorder = Color(0xFF272730),
    inputSurface = Color(0xFF1E1E25),
    inputBorder = Color(0xFF33333E),
    subtleInk = Color(0xFF9CA3AF),
    dividerLine = Color(0xFF2E2E38),
    homeBackground = Color(0xFF050506),
    homeCard = Color(0xFF121215),
    homeCardBorder = Color(0xFF1F1F25),
    iconChipSurface = Color(0xFF1C1C22),
    navBarSurface = Color(0xFF0A0A0C),
    navBarBorder = Color(0xFF1E1E24),
    watermarkPlane = Color(0xFF341217),
    friendsGreen = Color(0xFF1EA853)
)

val LocalTelefamTokens = staticCompositionLocalOf { LightTokens }

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFD90416),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFCE3E6),
    onPrimaryContainer = Color(0xFF6E0008),
    background = Color(0xFFFDF7F8),
    onBackground = Color(0xFF111114),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111114),
    surfaceVariant = Color(0xFFF3F4F6),
    onSurfaceVariant = Color(0xFF6B7280),
    outline = Color(0xFFDADCE2),
    error = Color(0xFFD90416),
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFE61022),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF38090E),
    onPrimaryContainer = Color(0xFFFFD9DC),
    background = Color(0xFF050506),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF121215),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF1C1C22),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF2E2E38),
    error = Color(0xFFFF4D5A),
    onError = Color.White
)

val TelefamTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    labelSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

val TelefamShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun TelefamTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val tokens = if (darkTheme) DarkTokens else LightTokens
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalTelefamTokens provides tokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TelefamTypography,
            shapes = TelefamShapes,
            content = content
        )
    }
}
