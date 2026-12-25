package de.filmregal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision

/**
 * Hintergrundbild für breite Flächen, ohne Köpfe abzuschneiden: Ist die Fläche deutlich breiter als das Bild
 * (16:9), steht es vollständig rechts und läuft links weich aus. Dahinter liegt dasselbe Bild winzig geladen
 * und groß gezogen – das ergibt passende, verschwommene Farben.
 */
@Composable
fun WideBackdrop(path: String?, modifier: Modifier = Modifier) {
    if (path == null) return
    val url = TMDB_BACKDROP + path
    BoxWithConstraints(modifier) {
        if (maxWidth / maxHeight < 2.1f) {
            // Fast passend: füllen und das Wenige eher unten abschneiden
            AsyncImage(url, null, contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.8f), modifier = Modifier.fillMaxSize())
            return@BoxWithConstraints
        }
        val tiny = ImageRequest.Builder(LocalContext.current).data(url).size(48).precision(Precision.EXACT).build()
        AsyncImage(tiny, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.8f), 1f to Night.copy(alpha = 0.45f))))
        AsyncImage(
            url, null, contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.8f),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(maxHeight * 16f / 9f)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.35f to Color.Black), blendMode = BlendMode.DstIn)
                },
        )
    }
}
