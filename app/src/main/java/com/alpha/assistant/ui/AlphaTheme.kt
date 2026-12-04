package com.alpha.assistant.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alpha.assistant.R
import com.alpha.assistant.tools.DrawingFont

/** A status tone: its ink on a page or a card, its soft fill, and the text on that fill. */
internal data class AlphaTone(val ink: Color, val soft: Color, val onSoft: Color)

/** The colors of one mode of the style sheet. */
internal data class AlphaColors(
    val canvas: Color, val card: Color, val line: Color, val stage: Color, val bubble: Color,
    val ink: Color, val muted: Color, val accent: Color, val onAccent: Color, val accentSoft: Color,
    val error: Color, val onError: Color, val errorSoft: Color, val onErrorSoft: Color,
    val success: AlphaTone, val warning: AlphaTone,
    /** A dot of a photo card that is not the shown photo (the target `.dot`, evidence/carousel-target-2026-12-01). */
    val dot: Color,
) {
    fun values(): List<Color> = listOf(canvas, card, line, stage, bubble, ink, muted, accent, onAccent, accentSoft, error, onError, errorSoft, onErrorSoft,
        success.ink, success.soft, success.onSoft, warning.ink, warning.soft, warning.onSoft, dot)

    /** The Material roles of the shell and of every generated screen: each role is one value above. */
    fun scheme(): ColorScheme = ColorScheme(
        primary = accent, onPrimary = onAccent, primaryContainer = accentSoft, onPrimaryContainer = ink, inversePrimary = accentSoft,
        secondary = muted, onSecondary = canvas, secondaryContainer = bubble, onSecondaryContainer = ink,
        tertiary = muted, onTertiary = canvas, tertiaryContainer = stage, onTertiaryContainer = ink,
        background = canvas, onBackground = ink, surface = canvas, onSurface = ink, surfaceVariant = stage, onSurfaceVariant = muted,
        // The tint is the surface itself, so an elevated part keeps its color.
        surfaceTint = canvas, inverseSurface = ink, inverseOnSurface = canvas,
        error = error, onError = onError, errorContainer = errorSoft, onErrorContainer = onErrorSoft,
        // A line around a control must read at 3 to 1, and the soft line of a card does not, so an outline is muted.
        // The scrim under a sheet is the darker of the ink and the canvas.
        outline = muted, outlineVariant = line, scrim = if (ink.luminance() < canvas.luminance()) ink else canvas,
        surfaceBright = card, surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = stage,
        surfaceContainerLow = card, surfaceContainerLowest = card, surfaceDim = stage,
        primaryFixed = accentSoft, primaryFixedDim = accentSoft, onPrimaryFixed = ink, onPrimaryFixedVariant = ink,
        secondaryFixed = bubble, secondaryFixedDim = bubble, onSecondaryFixed = ink, onSecondaryFixedVariant = muted,
        tertiaryFixed = stage, tertiaryFixedDim = stage, onTertiaryFixed = ink, onTertiaryFixedVariant = muted,
    )
}

/**
 * The one style sheet of the app (docs/superpowers/specs/2026-11-30-style-system-design.md, section 4): the shell and every generated screen
 * read these values, and no other code sets a color, a text style, or a corner (StyleSheetTest). The owner chose the warm light look and the
 * warm night of the dark variants from his target pictures.
 */
internal object AlphaStyle {
    val light = AlphaColors(
        canvas = Color(0xFFFBF5EC), card = Color(0xFFFFFDF8), line = Color(0xFFEBDFCC), stage = Color(0xFFF3EBDC), bubble = Color(0xFFF1E8D9),
        ink = Color(0xFF1E2B28), muted = Color(0xFF5F6A65), accent = Color(0xFF0E6B5B), onAccent = Color(0xFFFFFFFF), accentSoft = Color(0xFFDCEEE7),
        error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF), errorSoft = Color(0xFFFFDAD6), onErrorSoft = Color(0xFF93000A),
        success = AlphaTone(Color(0xFF19743C), Color(0xFFCFEFD8), Color(0xFF174E2D)),
        warning = AlphaTone(Color(0xFF835400), Color(0xFFFFE9BF), Color(0xFF693B10)),
        dot = Color(0xFFD9CCB6),
    )
    val dark = AlphaColors(
        canvas = Color(0xFF1A1714), card = Color(0xFF24201C), line = Color(0xFF3A342C), stage = Color(0xFF2E2924), bubble = Color(0xFF2B2621),
        // The label on the accent is the dark canvas (Alpha 54, S1): white read at 3.38 to 1, and a darker accent would fade its links on the canvas.
        ink = Color(0xFFF4ECDF), muted = Color(0xFFB7AC9C), accent = Color(0xFF2E9C84), onAccent = Color(0xFF1A1714), accentSoft = Color(0xFF1F3D36),
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorSoft = Color(0xFF93000A), onErrorSoft = Color(0xFFFFDAD6),
        success = AlphaTone(Color(0xFF8ADEA4), Color(0xFF1A462B), Color(0xFFCFEFD8)),
        warning = AlphaTone(Color(0xFFFFB957), Color(0xFF4C3314), Color(0xFFFFE9BF)),
        dot = Color(0xFF6A6052),
    )

    fun colors(dark: Boolean): AlphaColors = if (dark) this.dark else light

    /** Nunito, a variable font with a weight axis (assets/licenses/OFL-Nunito.txt). A script outside it, such as Korean, takes the system font. */
    val font = FontFamily((400..900 step 100).map {
        Font(R.font.nunito, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    })

    private fun text(size: Int, line: Int, weight: Int) =
        TextStyle(fontFamily = font, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp)

    val title = text(22, 28, 800)
    val heading = text(17, 22, 800)
    val body = text(15, 22, 500)
    val label = text(13, 18, 700)
    val small = text(12, 16, 600)

    /** The smallest size that a fitted text of a narrow control shrinks to when its style does not fit. It is not a text style. */
    val fitFloor = 10.sp
    /** The fit floor of a label in a circle of 40 dp, such as a weekday. */
    val fitFloorCircle = 8.sp

    /**
     * The colors of the one style of a drawing (tools/SurfaceStyle.kt), the same in both themes, and the drawer mixes them for the dark theme
     * (tools/SurfaceDrawing.kt): the soft shadows of the look target as ARGB, the whitening of a sky from its top to nothing, and the contact
     * mark of a picture on the ground.
     */
    val shadowSoft = 0x382b2410
    val shadowLight = 0x29000000
    val shadowLift = 0x291d2a40
    val shadowContact = 0x4d221c0c
    val skyTop = "#b3ffffff"
    val skyEnd = "#00ffffff"
    val contactMark = "#26221c0c"
    /** White as ARGB: the lightest color that a backdrop under a text can have. */
    val lightest = 0xFFFFFFFF.toInt()

    val cardCorner = 24.dp
    val blockCorner = 16.dp
    /** A card. */
    val card = RoundedCornerShape(cardCorner)
    /** A block inside a card, such as a row, a stage, or a field. */
    val block = RoundedCornerShape(blockCorner)
    /** A pill, a chip, a button, and a dot. */
    val pill = CircleShape
    /** The photo card of web photos (the target `.photo`, evidence/carousel-target-2026-12-01): the owner approved its 22 dp corner. */
    val photo = RoundedCornerShape(22.dp)
    /** The site pill on a web photo, the same in both themes because it lies on the photo: dark at 58 %, and its white text and glyph. */
    val photoPill = Color(0x94141414)
    val onPhoto = Color(0xFFFFFFFF)

    val space1 = 8.dp
    val space2 = 12.dp
    val space3 = 16.dp
    val space4 = 24.dp

    /** The corners of a bar of a chart: round at its top and nearly square at its base (the target `.chart .bar`, 12 px and 4 px). */
    val barTop = 12.dp
    val barBase = 4.dp
    /** The bar of a chart in [rect] with [barTop] and [barBase] corners, at the pixel density of [density]. */
    fun bar(rect: Rect, density: Density): RoundRect = with(density) {
        val top = CornerRadius(barTop.toPx())
        val base = CornerRadius(barBase.toPx())
        RoundRect(rect, topLeft = top, topRight = top, bottomRight = base, bottomLeft = base)
    }
}

internal val AlphaLightColors: ColorScheme = AlphaStyle.light.scheme()
internal val AlphaDarkColors: ColorScheme = AlphaStyle.dark.scheme()

internal fun alphaColorScheme(dark: Boolean): ColorScheme = if (dark) AlphaDarkColors else AlphaLightColors

/** The three corner sizes: blocks below a card, cards from large up. */
internal val AlphaShapes = Shapes(extraSmall = AlphaStyle.block, small = AlphaStyle.block, medium = AlphaStyle.block, large = AlphaStyle.card,
    extraLarge = AlphaStyle.card, largeIncreased = AlphaStyle.card, extraLargeIncreased = AlphaStyle.card, extraExtraLarge = AlphaStyle.card)

/** The five text styles in every slot of Material: titles, headings, labels, the body, and small text. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val AlphaTypography = AlphaStyle.run {
    Typography(
        displayLarge = title, displayMedium = title, displaySmall = title, headlineLarge = title, headlineMedium = title, headlineSmall = title,
        titleLarge = title, titleMedium = heading, titleSmall = label, bodyLarge = body, bodyMedium = body, bodySmall = small,
        labelLarge = label, labelMedium = label, labelSmall = small,
        displayLargeEmphasized = title, displayMediumEmphasized = title, displaySmallEmphasized = title, headlineLargeEmphasized = title,
        headlineMediumEmphasized = title, headlineSmallEmphasized = title, titleLargeEmphasized = title, titleMediumEmphasized = heading,
        titleSmallEmphasized = label, bodyLargeEmphasized = body, bodyMediumEmphasized = body, bodySmallEmphasized = small,
        labelLargeEmphasized = label, labelMediumEmphasized = label, labelSmallEmphasized = small,
    )
}

// For a word that does not fit, as at a large font scale. Without hyphenation, Android breaks the word anywhere and adds
// no hyphen, and it does not break after the hyphen of «Мини-». AlphyActivity keeps the device locale as the default,
// so the Russian patterns need the locale here.
internal val RussianHyphenation = TextStyle(hyphens = Hyphens.Auto, localeList = LocaleList("ru"))

/** The activity configuration reflects Alphy's appearance preference. */
@Composable
fun AlphaTheme(content: @Composable () -> Unit) {
    // The texts of a drawing take the font of the screen (tools/SurfaceDrawing.kt DrawingFont).
    val fonts = LocalFontFamilyResolver.current
    remember(fonts) { DrawingFont.load(fonts) }
    MaterialExpressiveTheme(colorScheme = alphaColorScheme(isSystemInDarkTheme()), motionScheme = MotionScheme.expressive(),
        shapes = AlphaShapes, typography = AlphaTypography, content = content)
}
