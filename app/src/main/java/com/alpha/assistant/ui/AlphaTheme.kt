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
import androidx.compose.ui.text.style.LineHeightStyle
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

/** The mark can use the exact context hue. Small text needs the stronger foreground. */
internal enum class ResonanceContext(private val light: Color, private val text: Color, private val night: Color) {
    Chat(Color(0xFF555AD7), Color(0xFF494EC4), Color(0xFFB0B3FF)),
    Learning(Color(0xFFA86A20), Color(0xFF885211), Color(0xFFF0BB75)),
    Health(Color(0xFF287D69), Color(0xFF1E6957), Color(0xFF80D6BD)),
    Control(Color(0xFF397EAB), Color(0xFF28648C), Color(0xFF8FCAF5)),
    Creation(Color(0xFF9C639E), Color(0xFF844D87), Color(0xFFDEAAE0));

    fun ink(dark: Boolean) = if (dark) night else light
    fun foreground(dark: Boolean) = if (dark) night else text
}

/** Shared visual roles for the shell, widgets and generated screens. */
internal object AlphaStyle {
    val voiceGlow = Color(0xFFA7A8F5)
    val voiceGlowDark = Color(0xFF7479D5)
    val composer = RoundedCornerShape(28.dp)
    val light = AlphaColors(
        canvas = Color(0xFFF7F6F2), card = Color(0xFFFFFFFF), line = Color(0xFFDFDDE4), stage = Color(0xFFF2F1F6), bubble = Color(0xFFE5E4F7),
        ink = Color(0xFF20232B), muted = Color(0xFF626670), accent = ResonanceContext.Chat.ink(false), onAccent = Color(0xFFFFFFFF), accentSoft = Color(0xFFEBEAFC),
        error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF), errorSoft = Color(0xFFFFDAD6), onErrorSoft = Color(0xFF93000A),
        success = AlphaTone(Color(0xFF19743C), Color(0xFFCFEFD8), Color(0xFF174E2D)),
        warning = AlphaTone(Color(0xFF835400), Color(0xFFFFE9BF), Color(0xFF693B10)),
        dot = Color(0xFFCCCBD7),
    )
    val dark = AlphaColors(
        canvas = Color(0xFF15171D), card = Color(0xFF20232C), line = Color(0xFF3C3D4B), stage = Color(0xFF292A36), bubble = Color(0xFF34355B),
        ink = Color(0xFFF1F1F5), muted = Color(0xFFBCBCCA), accent = ResonanceContext.Chat.ink(true), onAccent = Color(0xFF181942), accentSoft = Color(0xFF30315B),
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorSoft = Color(0xFF93000A), onErrorSoft = Color(0xFFFFDAD6),
        success = AlphaTone(Color(0xFF8ADEA4), Color(0xFF1A462B), Color(0xFFCFEFD8)),
        warning = AlphaTone(Color(0xFFFFB957), Color(0xFF4C3314), Color(0xFFFFE9BF)),
        dot = Color(0xFF656679),
    )

    fun colors(dark: Boolean): AlphaColors = if (dark) this.dark else light

    private fun variableFont(resource: Int, vararg weights: Int) = FontFamily(weights.map {
        Font(resource, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    })

    val font = variableFont(R.font.inter, 400, 500, 600, 700, 800, 900)
    val readingFont = variableFont(R.font.sourceserif4, 400, 600)
    // Diagram layout in kit/src/neat.js uses Nunito advances.
    val drawingFont = variableFont(R.font.nunito, 600)

    // Keep the full line box on both ends when a label wraps.
    private val lineBox = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

    private fun text(size: Int, line: Int, weight: Int, family: FontFamily = font, tracking: Double = 0.0) =
        TextStyle(fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp,
            lineHeightStyle = lineBox, letterSpacing = tracking.sp)

    val title = text(26, 32, 700, tracking = -0.7)
    val heading = text(17, 23, 600)
    val body = text(16, 24, 400)
    val label = text(14, 20, 600)
    val small = text(13, 18, 400)
    val readingTitle = text(28, 34, 600, readingFont, tracking = -0.65)
    val readingSection = text(21, 27, 600, readingFont, tracking = -0.3)
    val readingBody = text(18, 27, 400, readingFont)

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

    val cardCorner = 16.dp
    val blockCorner = 12.dp
    /** A card. */
    val card = RoundedCornerShape(cardCorner)
    val sheet = RoundedCornerShape(topStart = cardCorner, topEnd = cardCorner)
    val header = RoundedCornerShape(bottomStart = cardCorner, bottomEnd = cardCorner)
    /** A block inside a card, such as a row, a stage, or a field. */
    val block = RoundedCornerShape(blockCorner)
    /** A pill, a chip, a button, and a dot. */
    val pill = CircleShape
    val photo = RoundedCornerShape(20.dp)
    /** The site pill on a web photo, the same in both themes because it lies on the photo: dark at 58 %, and its white text and glyph. */
    val photoPill = Color(0x94141414)
    val onPhoto = Color(0xFFFFFFFF)
    /** A photo of a lesson as a paper print in the film look, the same in both themes: the ground under the cloth, the paper, and its shadow (assets/filmkit/film.js). */
    val filmGround = Color(0xFF073B49)
    val printPaper = Color(0xFFEDE1C8)
    val printShadow = Color(0x9E031319)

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

/** Illustration paints stay the same in both themes. Map controls use the active Material scheme. */
internal object MapArt {
    val white = Color.White
    val black = Color.Black
    val meadowRoad = Color(0xFFF3E2B8)
    val meadowDone = Color(0xFFFFB84D)
    val meadowFog = Color(0xFF4A5273)
    val sky = Color(0xFFAEDBFF)
    val horizon = Color(0xFFD8F0FF)
    val farHill = Color(0xFFBFE5A8)
    val meadow = Color(0xFF9FD488)
    val sun = Color(0xFFFFD76A)
    val mountain = Color(0xFF9DB3C8)
    val hill = Color(0xFFA9DB93)
    val slope = Color(0xFFB6E19C)
    val trunk = Color(0xFF8A6A4A)
    val leaves = Color(0xFF6FBF73)
    val foliage = Color(0xFF7FCB80)
    val spaceRoad = Color(0xFF4A5890)
    val gold = Color(0xFFFFC857)
    val spaceFog = Color(0xFFC9D2F0)
    val spaceTop = Color(0xFF0B1030)
    val spaceMiddle = Color(0xFF1D2647)
    val spaceBottom = Color(0xFF3B2E6B)
    val starlight = Color(0xFFFFE9A8)
    val planetRing = Color(0xFFE9C98A)
    val planet = Color(0xFFE7A86B)
    val moon = Color(0xFFE8EAF2)
    val moonShadow = Color(0xFF141B33)
    val cometTail = Color(0xFF9FD0FF)
    val comet = Color(0xFFDDF0FF)
    val ocean = Color(0xFF2E7BD6)
    val land = Color(0xFF5DBB7A)
    val atmosphere = Color(0xFF8FD0FF)
    val completedRing = Color(0xFF6FCF97)
    val lockedRing = Color(0xFFC9CCD6)
    val lockedFill = Color(0xFFEEF0F4)
}

internal val AlphaLightColors: ColorScheme = AlphaStyle.light.scheme()
internal val AlphaDarkColors: ColorScheme = AlphaStyle.dark.scheme()

internal fun alphaColorScheme(dark: Boolean): ColorScheme = if (dark) AlphaDarkColors else AlphaLightColors

/** Material uses the block radius below large and the card radius from large up. */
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
    DrawingFont.load(LocalFontFamilyResolver.current)
    MaterialExpressiveTheme(colorScheme = alphaColorScheme(isSystemInDarkTheme()), motionScheme = MotionScheme.expressive(),
        shapes = AlphaShapes, typography = AlphaTypography, content = content)
}
