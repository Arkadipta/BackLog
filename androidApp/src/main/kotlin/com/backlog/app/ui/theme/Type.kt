package com.backlog.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.backlog.app.R

/**
 * Roboto Flex (D41), bundled in `res/font` so it's there for the first frame
 * and offline. It's Google Fonts' variable font with only its weight, width
 * and optical-size axes kept (5.5's Notes say how it was cut). A family
 * matches a style by weight only, so each width is its own family, with a
 * face for every weight the app asks for; the variation settings, not the
 * weight, give the face its shape.
 */
private fun robotoFlex(width: Float): FontFamily = FontFamily(
    listOf(300, 400, 500, 550, 600, 650, 700, 800).map { weight ->
        Font(
            R.font.roboto_flex,
            FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
        )
    },
)

/** Body text, labels and rows. */
val RobotoFlex: FontFamily = robotoFlex(100f)

/** Titles and big counts: the handoff's 110–120 % width. */
val RobotoFlexWide: FontFamily = robotoFlex(115f)

private val Base = Typography()

private fun TextStyle.flex(weight: Int? = null) =
    copy(fontFamily = RobotoFlex, fontWeight = weight?.let(::FontWeight) ?: fontWeight)

private fun TextStyle.wide(weight: Int) = copy(fontFamily = RobotoFlexWide, fontWeight = FontWeight(weight))

/**
 * Material's scale in Roboto Flex, with the handoff's sizes where it gives
 * them: screen and task titles 32 sp (`headlineLarge`, its emphasized form
 * for screen titles), list rows 17 sp (`bodyLarge`), meta 13 sp
 * (`labelMedium`) and section labels 14 sp semibold (`titleSmall`).
 * Emphasized styles are wider and heavier, for Expressive components.
 */
val BackLogTypography = Typography(
    displayLarge = Base.displayLarge.flex(),
    displayMedium = Base.displayMedium.flex(),
    displaySmall = Base.displaySmall.flex(),
    headlineLarge = Base.headlineLarge.wide(650).copy(fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-0.3).sp),
    headlineMedium = Base.headlineMedium.wide(600),
    headlineSmall = Base.headlineSmall.wide(600),
    titleLarge = Base.titleLarge.flex(500),
    titleMedium = Base.titleMedium.flex(500),
    titleSmall = Base.titleSmall.flex(600),
    bodyLarge = Base.bodyLarge.flex().copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
    bodyMedium = Base.bodyMedium.flex(),
    bodySmall = Base.bodySmall.flex(),
    labelLarge = Base.labelLarge.flex(500),
    labelMedium = Base.labelMedium.flex(500).copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
    labelSmall = Base.labelSmall.flex(500),
    displayLargeEmphasized = Base.displayLarge.wide(700),
    displayMediumEmphasized = Base.displayMedium.wide(700),
    // The Home tiles' counts.
    displaySmallEmphasized = Base.displaySmall.wide(700).copy(fontSize = 40.sp, lineHeight = 44.sp),
    headlineLargeEmphasized = Base.headlineLarge.wide(700).copy(fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-0.4).sp),
    headlineMediumEmphasized = Base.headlineMedium.wide(700),
    headlineSmallEmphasized = Base.headlineSmall.wide(700),
    titleLargeEmphasized = Base.titleLarge.wide(650),
    titleMediumEmphasized = Base.titleMedium.flex(650),
    titleSmallEmphasized = Base.titleSmall.flex(700),
    bodyLargeEmphasized = Base.bodyLarge.flex(600).copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
    bodyMediumEmphasized = Base.bodyMedium.flex(600),
    bodySmallEmphasized = Base.bodySmall.flex(600),
    labelLargeEmphasized = Base.labelLarge.flex(650),
    labelMediumEmphasized = Base.labelMedium.flex(600).copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
    // The status pill: 12 sp bold capitals.
    labelSmallEmphasized = Base.labelSmall.flex(700).copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
)
