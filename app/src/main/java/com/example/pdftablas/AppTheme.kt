package com.example.pdftablas

import android.graphics.Color

/**
 * Temas de la app. Cada tema nuevo parte del claro o del oscuro (isDark) y solo cambia
 * los colores que indica en [overrides], usando como clave el color de ese tema base.
 */
enum class AppTheme(
    val label: String,
    val isDark: Boolean,
    val headerBackground: Int = Color.rgb(38, 57, 82),
    val overrides: Map<Int, Int> = emptyMap(),
) {
    LIGHT("Claro", false),
    DARK("Oscuro", true),
    EVERFOREST(
        "Everforest", true, hex("#425047"),
        darkPalette(
            text = "#D3C6AA", muted = "#9DA9A0", background = "#232A2E", surface = "#2D353B",
            alternate = "#343F44", border = "#4F585E", button = "#3D484D", active = "#425047",
            accent = "#A7C080", sum = "#3A515D", painted = "#6B4A33", blue = "#7FBBB3", red = "#E67E80",
        ),
    ),
    GRUVBOX(
        "Gruvbox Dark", true, hex("#504945"),
        darkPalette(
            text = "#EBDBB2", muted = "#A89984", background = "#1D2021", surface = "#282828",
            alternate = "#32302F", border = "#504945", button = "#3C3836", active = "#665C54",
            accent = "#FABD2F", sum = "#3A5255", painted = "#7C4A1E", blue = "#83A598", red = "#FB6A5B",
        ),
    ),
    NORD(
        "Nord", true, hex("#4C566A"),
        darkPalette(
            text = "#ECEFF4", muted = "#C2CAD8", background = "#2E3440", surface = "#3B4252",
            alternate = "#434C5E", border = "#4C566A", button = "#434C5E", active = "#52709A",
            accent = "#88C0D0", sum = "#4C6A8A", painted = "#7A5A48", blue = "#8FD0E0", red = "#E5929A",
        ),
    ),
    TOKYO_NIGHT(
        "Tokyo Night", true, hex("#3B4261"),
        darkPalette(
            text = "#C0CAF5", muted = "#9AA5CE", background = "#16161E", surface = "#1A1B26",
            alternate = "#24283B", border = "#3B4261", button = "#292E42", active = "#3D59A1",
            accent = "#7AA2F7", sum = "#2E4A7D", painted = "#6E4A2F", blue = "#7DCFFF", red = "#F7768E",
        ),
    ),
    ROSE_PINE_DAWN(
        "Rosé Pine Dawn", false, hex("#286983"),
        lightPalette(
            text = "#575279", muted = "#6E6A86", background = "#FAF4ED", surface = "#FFFAF3",
            alternate = "#F4EDE8", border = "#DFDAD9", button = "#F2E9E1", active = "#E4D7EA",
            accent = "#907AA9", sum = "#CFE3E6", painted = "#F4C99B", blue = "#286983", red = "#A4526A",
        ),
    ),
}

private fun hex(value: String): Int = Color.parseColor(value)

private fun darkPalette(
    text: String, muted: String, background: String, surface: String, alternate: String,
    border: String, button: String, active: String, accent: String, sum: String,
    painted: String, blue: String, red: String,
): Map<Int, Int> = mapOf(
    Color.rgb(232, 236, 243) to hex(text), // texto e iconos
    Color.rgb(180, 193, 209) to hex(muted), // texto secundario
    Color.rgb(20, 25, 33) to hex(background),
    Color.rgb(36, 44, 55) to hex(surface), // tabla y paneles
    Color.rgb(42, 51, 63) to hex(alternate), // filas alternas
    Color.rgb(70, 81, 96) to hex(border),
    Color.rgb(49, 59, 72) to hex(button),
    Color.rgb(85, 98, 114) to hex(border), // borde del botón
    Color.rgb(40, 85, 130) to hex(active), // botón activado
    Color.rgb(116, 172, 226) to hex(accent), // borde activado
    Color.rgb(48, 75, 104) to hex(active), // pestaña elegida
    Color.rgb(116, 160, 205) to hex(accent), // borde de la pestaña
    Color.rgb(44, 80, 115) to hex(sum), // celdas sumadas
    Color.rgb(113, 69, 33) to hex(painted), // celdas marcadas
    Color.rgb(140, 190, 255) to hex(blue),
    Color.rgb(255, 130, 130) to hex(red),
)

private fun lightPalette(
    text: String, muted: String, background: String, surface: String, alternate: String,
    border: String, button: String, active: String, accent: String, sum: String,
    painted: String, blue: String, red: String,
): Map<Int, Int> = mapOf(
    Color.rgb(34, 45, 59) to hex(text),
    Color.rgb(45, 55, 72) to hex(text), // iconos
    Color.rgb(38, 57, 82) to hex(text), // botones y pestañas
    Color.rgb(24, 38, 58) to hex(text), // Oracle WMS
    Color.rgb(78, 94, 112) to hex(muted),
    Color.rgb(90, 100, 112) to hex(muted),
    Color.rgb(100, 115, 135) to hex(muted),
    Color.rgb(70, 80, 95) to hex(muted),
    Color.rgb(245, 247, 250) to hex(background),
    Color.WHITE to hex(surface),
    Color.rgb(247, 249, 252) to hex(alternate),
    Color.rgb(222, 228, 235) to hex(border),
    Color.rgb(215, 222, 231) to hex(border),
    Color.rgb(218, 225, 233) to hex(border),
    Color.rgb(198, 205, 214) to hex(border),
    Color.rgb(230, 233, 237) to hex(button),
    Color.rgb(190, 218, 247) to hex(active),
    Color.rgb(104, 151, 199) to hex(accent),
    Color.rgb(224, 235, 248) to hex(active),
    Color.rgb(139, 165, 195) to hex(accent),
    Color.rgb(189, 221, 255) to hex(sum),
    Color.rgb(255, 190, 110) to hex(painted),
    Color.rgb(25, 82, 175) to hex(blue),
    Color.rgb(25, 100, 177) to hex(blue),
    Color.rgb(190, 35, 35) to hex(red),
)