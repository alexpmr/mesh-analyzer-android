package com.pt2vhf.meshanalyzer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.pt2vhf.meshanalyzer.core.Noise
import com.pt2vhf.meshanalyzer.core.Quality

/**
 * The colours of the signal levels, and of the coverage from the least to the most confirmed, as a weather radar shows the
 * rain: red is the densest. Those of [COLOR_BLIND] stay apart in every common kind of colour blindness,
 * and its coverage is one colour that darkens.
 */
enum class Palette(private val strong: Color, private val fair: Color, private val weak: Color, val heat: List<Pair<Float, Color>>) {
    USUAL(
        Color(0xFF15803D), Color(0xFFF59E0B), Color(0xFFDC2626),
        listOf(0f to Color(0xFF4ADE80), 0.2f to Color(0xFF22C55E), 0.4f to Color(0xFFFACC15), 0.7f to Color(0xFFF97316), 1f to Color(0xFFDC2626)),
    ),
    COLOR_BLIND(
        Color(0xFF2563EB), Color(0xFFD99A00), Color(0xFFA21A5B),
        listOf(0f to Color(0xFFA5C8FC), 0.4f to Color(0xFF5B94F5), 0.7f to Color(0xFF2456C9), 1f to Color(0xFF122B75)),
    ),
    ;

    /** From the least to the loudest noise. The louder, the darker, whatever the palette. */
    fun of(noise: Noise) = when (noise) {
        Noise.QUIET -> Color(0xFFCD5AEB)
        Noise.MODERATE -> Color(0xFF7D2DC8)
        Noise.LOUD -> Color(0xFF2D0A5F)
    }

    fun of(quality: Quality) = when (quality) {
        Quality.STRONG -> strong
        Quality.FAIR -> fair
        Quality.WEAK -> weak
        Quality.SILENT -> Color(0xFF64748B)
    }
}

val LocalPalette = staticCompositionLocalOf { Palette.USUAL }

val Quality.color: Color
    @Composable get() = LocalPalette.current.of(this)
