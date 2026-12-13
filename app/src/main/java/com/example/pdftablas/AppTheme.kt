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
    CARMESI(
        "Carmesí", true, hex("#8B1E2D"),
        darkPalette(
            text = "#F5E6E8", muted = "#C4A3A8", background = "#120A0C", surface = "#1C0F12",
            alternate = "#271519", border = "#4D272E", button = "#35191F", active = "#7A1F2B",
            accent = "#FF4D5E", sum = "#5A2A45", painted = "#6E4A1E", blue = "#8CC8FF", red = "#FF7A85",
        ),
    ),
    VINO(
        "Vino", true, hex("#6B2D42"),
        darkPalette(
            text = "#EBDDE0", muted = "#B89DA4", background = "#1C1216", surface = "#261920",
            alternate = "#30212A", border = "#50353F", button = "#3A2730", active = "#6B2D42",
            accent = "#C9728A", sum = "#4A3A5E", painted = "#6E4A2A", blue = "#9CC3E6", red = "#F0929C",
        ),
    ),
    OCEANO(
        "Océano", true, hex("#14507A"),
        darkPalette(
            text = "#E0EEF7", muted = "#98B4C8", background = "#07141F", surface = "#0C1F2E",
            alternate = "#12293C", border = "#24465F", button = "#163248", active = "#14507A",
            accent = "#4FC3F7", sum = "#1F5C6B", painted = "#6B4A2B", blue = "#81D4FA", red = "#FF8A8A",
        ),
    ),
    AZUL_ELECTRICO(
        "Azul eléctrico", true, hex("#1746C8"),
        darkPalette(
            text = "#EAF0FF", muted = "#9FAFD6", background = "#05070F", surface = "#0B0F1C",
            alternate = "#121829", border = "#26345C", button = "#151D36", active = "#1746C8",
            accent = "#3D8BFF", sum = "#23407A", painted = "#704620", blue = "#6FB1FF", red = "#FF7D8E",
        ),
    ),
    ESMERALDA(
        "Esmeralda", true, hex("#14664C"),
        darkPalette(
            text = "#E2F2EA", muted = "#9BBCAE", background = "#08150F", surface = "#0E2018",
            alternate = "#142B21", border = "#27493A", button = "#173327", active = "#14664C",
            accent = "#4ADE9C", sum = "#1E5560", painted = "#6B4E24", blue = "#86CFE8", red = "#FF8C85",
        ),
    ),
    HACKER(
        "Hacker", true, hex("#0E4A1A"),
        darkPalette(
            text = "#4FC266", muted = "#3B9450", background = "#000000", surface = "#050B06",
            alternate = "#0A150C", border = "#1C4A26", button = "#0C1C0F", active = "#0E4A1A",
            accent = "#2E9E45", sum = "#0D4A4A", painted = "#5A4A10", blue = "#5CE1FF", red = "#FF6B6B",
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