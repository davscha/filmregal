package de.filmregal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage

/**
 * Hintergrundbild für breite Flächen, ohne Köpfe abzuschneiden: Ist die Fläche deutlich breiter als das Bild
 * (16:9), steht es vollständig rechts und läuft links weich in den Hintergrund aus. Dort ist Platz für den Titel.
 */
@Composable
fun WideBackdrop(path: String?, modifier: Modifier = Modifier, fade: Color = PlusBack) {
    if (path == null) return
    BoxWithConstraints(modifier) {
        val broad = maxWidth / maxHeight >= 2.1f
        if (broad) Box(Modifier.fillMaxSize().background(fade))
        Box(if (broad) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(maxHeight * 16f / 9f) else Modifier.fillMaxSize()) {
            // Passt es nicht ganz, wird eher unten als oben abgeschnitten
            AsyncImage(TMDB_BACKDROP + path, null, contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.8f), modifier = Modifier.fillMaxSize())
            // Mehrere Stufen, damit der Übergang ohne sichtbare Kante beginnt und endet
            if (broad) Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to fade, 0.03f to fade, 0.12f to fade.copy(alpha = 0.8f), 0.24f to fade.copy(alpha = 0.4f),
                        0.36f to fade.copy(alpha = 0.12f), 0.48f to Color.Transparent,
                    )
                )
            )
        }
    }
}
