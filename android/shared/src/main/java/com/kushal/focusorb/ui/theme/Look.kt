package com.kushal.focusorb.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The colours of the orb and the sky. A theme changes nothing else: shapes, sizes, movement and words
 * are the same in all of them. Backgrounds and text stay neutral too, so everything is as easy to read.
 *
 * @param liquid Four colours that flow through each other in the orb. The first two are beside each
 *   other, as are the last two, the first and third, and the second and fourth. Colours that turn grey
 *   together, like teal and orange, should meet as rarely as possible.
 * @param deep The orb's shadows.
 * @param pale The orb's brightest light.
 * @param alert What the orb turns to when a distraction lands. It must stand out from [liquid].
 * @param heart The middle of a star.
 * @param stars Every session gets one of these. The light at the end of its rays has the next one.
 * @param dust The stardust, in the sky and around each star.
 * @param field The small background stars.
 * @param haze The soft light behind the band of stardust.
 * @param accent Links and what is selected.
 */
enum class Look(
    val title: String,
    val liquid: List<Color>,
    val deep: Color,
    val pale: Color,
    val alert: Color,
    val heart: Color,
    val stars: List<Color>,
    val dust: List<Color>,
    val field: List<Color>,
    val haze: List<Color>,
    val accent: Color
) {
    FROST("Frost", colours(0xFF637982, 0xFF637982, 0xFF637982, 0xFF637982),
        deep = Color(0xFF0D1215), pale = Color(0xFFE6F7FF), alert = Color(0xFFFF7A6B), heart = Color(0xFFEBF9FF),
        stars = colours(0xFFBDE6FF), dust = colours(0xFFDBEDF2),
        field = colours(0xFFFFFFFF, 0xFFDBEDF2, 0xFFB3C9D4), haze = colours(0xFFB3C9D4), accent = Color(0xFFDCEDF2)),
    AURORA("Aurora", colours(0xFF12B892, 0xFF1E9FC9, 0xFF9AD97A, 0xFFC85C9C),
        deep = Color(0xFF03201F), pale = Color(0xFFF2FFE9), alert = Color(0xFFFF4A3A), heart = Color(0xFFF4FFF2),
        stars = colours(0xFF2EE6A8, 0xFF38CDFF, 0xFFB4F04A, 0xFFFF5FA8, 0xFFFFE27A),
        dust = colours(0xFF7DF2CB, 0xFF8ADFFF, 0xFFD3F59A, 0xFFFFA3CD),
        field = colours(0xFFFFFFFF, 0xFFB9F5DF, 0xFF9CD8EE), haze = colours(0xFF1FB893, 0xFF2A9FC4, 0xFFB0578F),
        accent = Color(0xFF9DF0D3)),
    NEBULA("Nebula", colours(0xFF0E8794, 0xFFE8A544, 0xFF3DB8A8, 0xFFCB6E38),
        deep = Color(0xFF0A1C20), pale = Color(0xFFFFF4DC), alert = Color(0xFFFF2E24), heart = Color(0xFFFFFAF0),
        stars = colours(0xFFFFB032, 0xFF35D6CC, 0xFFFF6A38, 0xFFFFDD8A, 0xFF6FE8D4),
        dust = colours(0xFFFFD48A, 0xFF8AE8DF, 0xFFFFA585),
        field = colours(0xFFFFFFFF, 0xFFFFE3B3, 0xFFA5DDD8), haze = colours(0xFF178F99, 0xFFC98A35, 0xFFB5522F),
        accent = Color(0xFFFFD899)),
    OPAL("Opal", colours(0xFF6FDCCB, 0xFFF58BB4, 0xFFF5D584, 0xFFF7A07C),
        deep = Color(0xFF2A2130), pale = Color(0xFFFFF9F2), alert = Color(0xFFFF3B30), heart = Color(0xFFFFFCF8),
        stars = colours(0xFF58F0CC, 0xFFFF9C66, 0xFFFF74AE, 0xFFFFD45C, 0xFF7AD4FF),
        dust = colours(0xFFA8F2E0, 0xFFFFC4A6, 0xFFFFB3D2, 0xFFFFE6A3),
        field = colours(0xFFFFFFFF, 0xFFFFDDE8, 0xFFC4EEE6), haze = colours(0xFF6CB8AC, 0xFFC97C98, 0xFFC9A56C),
        accent = Color(0xFFFFCFDD)),
    DUSK("Dusk", colours(0xFFC92F63, 0xFFF4724A, 0xFF7A2F78, 0xFFF7B04E),
        deep = Color(0xFF260A1C), pale = Color(0xFFFFF1DA), alert = Color(0xFFFF1E1E), heart = Color(0xFFFFF9F0),
        stars = colours(0xFFFF7A3C, 0xFFFFC048, 0xFFFF4F7E, 0xFFFFDD9A, 0xFFD860B8),
        dust = colours(0xFFFFB48F, 0xFFFFDC99, 0xFFFFA1B9),
        field = colours(0xFFFFFFFF, 0xFFFFE0C2, 0xFFF0B8C8), haze = colours(0xFF8F3074, 0xFFC4456A, 0xFFD07A3C),
        accent = Color(0xFFFFC9A3));

    /** Whether the orb has colours to show. Frost is only light and shade. */
    val vivid get() = this != FROST
}

private fun colours(vararg argb: Long) = argb.map { Color(it) }

val LocalLook = staticCompositionLocalOf { Look.FROST }

/** The theme that was chosen. Reading [get] in a composable redraws it when the choice changes. */
object LookChoice {
    private var chosen by mutableStateOf<Look?>(null)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("look", Context.MODE_PRIVATE)

    // An unknown name can only come from another version of the app, so it falls back to Frost.
    fun get(context: Context): Look = chosen
        ?: prefs(context).getString("name", null).let { name -> Look.entries.firstOrNull { it.name == name } ?: Look.FROST }

    fun set(context: Context, look: Look) {
        chosen = look
        prefs(context).edit().putString("name", look.name).apply()
    }
}
