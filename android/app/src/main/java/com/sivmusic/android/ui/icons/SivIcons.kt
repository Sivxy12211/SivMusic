package com.sivmusic.android.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hand-drawn SivMusic icon set on a 24x24 viewport. Stroke icons inherit tint from `Icon`;
 * playback glyphs are filled so they hold weight at a distance.
 */
object SivIcons {
    val ArrowBack = icon("ArrowBack", autoMirror = true) { stroke { back() } }
    val Close = icon("Close") { stroke { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) } }
    val ChevronDown = icon("ChevronDown") { stroke { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) } }
    val ChevronRight = icon("ChevronRight", autoMirror = true) { stroke { moveTo(9f, 5.5f); lineTo(15.5f, 12f); lineTo(9f, 18.5f) } }

    val Play = icon("Play") {
        both(1.8f) { moveTo(8f, 5.2f); lineTo(19f, 12f); lineTo(8f, 18.8f); close() }
    }
    val Pause = icon("Pause") {
        stroke(3.4f) { moveTo(8.5f, 5.2f); lineTo(8.5f, 18.8f); moveTo(15.5f, 5.2f); lineTo(15.5f, 18.8f) }
    }
    val Next = icon("Next") {
        both(1.6f) { moveTo(6f, 6f); lineTo(15f, 12f); lineTo(6f, 18f); close() }
        stroke(2.6f) { moveTo(17.6f, 6.2f); lineTo(17.6f, 17.8f) }
    }
    val Previous = icon("Previous") {
        both(1.6f) { moveTo(18f, 6f); lineTo(9f, 12f); lineTo(18f, 18f); close() }
        stroke(2.6f) { moveTo(6.4f, 6.2f); lineTo(6.4f, 17.8f) }
    }
    val Shuffle = icon("Shuffle") {
        stroke {
            moveTo(3f, 7f); horizontalLineTo(6.2f)
            curveTo(8.4f, 7f, 9.7f, 8.2f, 11f, 10f)
            lineTo(13.4f, 13.6f)
            curveTo(14.6f, 15.4f, 15.9f, 17f, 18.1f, 17f)
            horizontalLineTo(21f)
            moveTo(3f, 17f); horizontalLineTo(6.2f)
            curveTo(7.5f, 17f, 8.5f, 16.6f, 9.3f, 15.9f)
            moveTo(14.2f, 8.1f)
            curveTo(15.1f, 7.4f, 16.1f, 7f, 17.4f, 7f)
            horizontalLineTo(21f)
            moveTo(18.5f, 4.5f); lineTo(21f, 7f); lineTo(18.5f, 9.5f)
            moveTo(18.5f, 14.5f); lineTo(21f, 17f); lineTo(18.5f, 19.5f)
        }
    }
    val Repeat = icon("Repeat") {
        stroke {
            moveTo(17f, 3.2f); lineTo(20f, 6.2f); lineTo(17f, 9.2f)
            moveTo(20f, 6.2f); horizontalLineTo(8f)
            curveTo(5.8f, 6.2f, 4f, 8f, 4f, 10.2f)
            verticalLineTo(11f)
            moveTo(7f, 20.8f); lineTo(4f, 17.8f); lineTo(7f, 14.8f)
            moveTo(4f, 17.8f); horizontalLineTo(16f)
            curveTo(18.2f, 17.8f, 20f, 16f, 20f, 13.8f)
            verticalLineTo(13f)
        }
    }
    val RepeatOne = icon("RepeatOne") {
        stroke {
            moveTo(17f, 3.2f); lineTo(20f, 6.2f); lineTo(17f, 9.2f)
            moveTo(20f, 6.2f); horizontalLineTo(8f)
            curveTo(5.8f, 6.2f, 4f, 8f, 4f, 10.2f)
            verticalLineTo(11f)
            moveTo(7f, 20.8f); lineTo(4f, 17.8f); lineTo(7f, 14.8f)
            moveTo(4f, 17.8f); horizontalLineTo(16f)
            curveTo(18.2f, 17.8f, 20f, 16f, 20f, 13.8f)
            verticalLineTo(13f)
            moveTo(10.8f, 10.6f); lineTo(12.4f, 9.4f); verticalLineTo(14.6f)
        }
    }
    val Heart = icon("Heart") { stroke { heart() } }
    val HeartFilled = icon("HeartFilled") { fill { heart() } }
    val Search = icon("Search") {
        stroke {
            circle(11f, 11f, 6.6f)
            moveTo(15.9f, 15.9f); lineTo(20.5f, 20.5f)
        }
    }
    val Home = icon("Home") {
        stroke {
            moveTo(3.8f, 10.6f); lineTo(12f, 3.8f); lineTo(20.2f, 10.6f); verticalLineTo(19.4f)
            curveTo(20.2f, 20.3f, 19.5f, 21f, 18.6f, 21f)
            horizontalLineTo(15.2f); verticalLineTo(14.6f); horizontalLineTo(8.8f); verticalLineTo(21f)
            horizontalLineTo(5.4f)
            curveTo(4.5f, 21f, 3.8f, 20.3f, 3.8f, 19.4f)
            close()
        }
    }
    val Library = icon("Library") {
        stroke {
            moveTo(5f, 4.5f); verticalLineTo(19.5f)
            moveTo(9.4f, 4.5f); verticalLineTo(19.5f)
            moveTo(13.8f, 4.5f); verticalLineTo(19.5f)
            moveTo(17.8f, 5.4f); lineTo(20.4f, 18.8f)
            moveTo(3f, 19.5f); horizontalLineTo(18f)
        }
    }
    val Settings = icon("Settings") {
        stroke {
            circle(12f, 12f, 3.1f)
            circle(12f, 12f, 7f)
        }
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45).toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            stroke(1.9f) {
                moveTo(12f + c * 7.4f, 12f + s * 7.4f)
                lineTo(12f + c * 9.4f, 12f + s * 9.4f)
            }
        }
    }
    val Download = icon("Download") {
        stroke {
            moveTo(12f, 3.8f); verticalLineTo(14.8f)
            moveTo(7.5f, 10.4f); lineTo(12f, 14.9f); lineTo(16.5f, 10.4f)
            moveTo(5f, 20f); horizontalLineTo(19f)
        }
    }
    val DownloadDone = icon("DownloadDone") {
        stroke {
            circle(12f, 12f, 8.6f)
            moveTo(8f, 12.3f); lineTo(10.8f, 15.1f); lineTo(16.2f, 9.5f)
        }
    }
    val Check = icon("Check") { stroke { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f) } }
    val Plus = icon("Plus") { stroke { moveTo(12f, 5f); verticalLineTo(19f); moveTo(5f, 12f); horizontalLineTo(19f) } }
    val More = icon("More") {
        fill { circle(12f, 5.4f, 1.55f); circle(12f, 12f, 1.55f); circle(12f, 18.6f, 1.55f) }
    }
    val MoreHorizontal = icon("MoreHorizontal") {
        fill { circle(5.4f, 12f, 1.55f); circle(12f, 12f, 1.55f); circle(18.6f, 12f, 1.55f) }
    }
    val Queue = icon("Queue") {
        stroke {
            moveTo(4f, 6f); horizontalLineTo(16f)
            moveTo(4f, 11f); horizontalLineTo(16f)
            moveTo(4f, 16f); horizontalLineTo(11f)
            circle(17.4f, 17.2f, 2.3f)
            moveTo(19.7f, 17.2f); verticalLineTo(6.6f); lineTo(22f, 7.5f)
        }
    }
    val Lyrics = icon("Lyrics") {
        stroke {
            moveTo(5f, 5.2f); horizontalLineTo(19f)
            curveTo(20.1f, 5.2f, 21f, 6.1f, 21f, 7.2f)
            verticalLineTo(14.4f)
            curveTo(21f, 15.5f, 20.1f, 16.4f, 19f, 16.4f)
            horizontalLineTo(12.2f); lineTo(7.6f, 20.2f); verticalLineTo(16.4f); horizontalLineTo(5f)
            curveTo(3.9f, 16.4f, 3f, 15.5f, 3f, 14.4f)
            verticalLineTo(7.2f)
            curveTo(3f, 6.1f, 3.9f, 5.2f, 5f, 5.2f)
            close()
            moveTo(7f, 9.4f); horizontalLineTo(17f)
            moveTo(7f, 12.6f); horizontalLineTo(13f)
        }
    }
    val Equalizer = icon("Equalizer") {
        stroke {
            moveTo(6f, 4f); verticalLineTo(20f)
            moveTo(12f, 4f); verticalLineTo(20f)
            moveTo(18f, 4f); verticalLineTo(20f)
        }
        fill {
            circle(6f, 14.4f, 2.3f)
            circle(12f, 8.2f, 2.3f)
            circle(18f, 11.6f, 2.3f)
        }
    }
    val VolumeHigh = icon("VolumeHigh") {
        stroke {
            speaker()
            moveTo(15.2f, 9.2f)
            curveTo(16.3f, 10.7f, 16.3f, 13.3f, 15.2f, 14.8f)
            moveTo(17.8f, 6.6f)
            curveTo(20.2f, 9.6f, 20.2f, 14.4f, 17.8f, 17.4f)
        }
    }
    val VolumeLow = icon("VolumeLow") {
        stroke {
            speaker()
            moveTo(15.2f, 9.2f)
            curveTo(16.3f, 10.7f, 16.3f, 13.3f, 15.2f, 14.8f)
        }
    }
    val VolumeMute = icon("VolumeMute") {
        stroke {
            speaker()
            moveTo(15.4f, 9.4f); lineTo(20f, 14.6f)
            moveTo(20f, 9.4f); lineTo(15.4f, 14.6f)
        }
    }
    val Moon = icon("Moon") {
        stroke {
            moveTo(20f, 14.6f)
            curveTo(18.9f, 18.9f, 14.9f, 21.4f, 10.5f, 20.6f)
            curveTo(6.1f, 19.8f, 3.1f, 15.6f, 3.9f, 11.2f)
            curveTo(4.6f, 7.3f, 7.8f, 4.4f, 11.8f, 4f)
            curveTo(9.9f, 7.4f, 11.4f, 11.2f, 14.8f, 12.3f)
            curveTo(16.7f, 12.9f, 18.6f, 12.6f, 20f, 14.6f)
            close()
        }
    }
    val Share = icon("Share") {
        stroke {
            moveTo(12f, 15.2f); verticalLineTo(4f)
            moveTo(8f, 7.8f); lineTo(12f, 3.8f); lineTo(16f, 7.8f)
            moveTo(5f, 11f); verticalLineTo(18.6f)
            curveTo(5f, 19.9f, 6.1f, 21f, 7.4f, 21f)
            horizontalLineTo(16.6f)
            curveTo(17.9f, 21f, 19f, 19.9f, 19f, 18.6f)
            verticalLineTo(11f)
        }
    }
    val Clock = icon("Clock") {
        stroke {
            circle(12f, 12f, 8.6f)
            moveTo(12f, 7.4f); verticalLineTo(12f); lineTo(15.2f, 14f)
        }
    }
    val Folder = icon("Folder") {
        stroke {
            moveTo(3.4f, 7.6f)
            curveTo(3.4f, 6.5f, 4.3f, 5.6f, 5.4f, 5.6f)
            horizontalLineTo(9.2f); lineTo(11.4f, 8.2f); horizontalLineTo(18.6f)
            curveTo(19.7f, 8.2f, 20.6f, 9.1f, 20.6f, 10.2f)
            verticalLineTo(17.8f)
            curveTo(20.6f, 18.9f, 19.7f, 19.8f, 18.6f, 19.8f)
            horizontalLineTo(5.4f)
            curveTo(4.3f, 19.8f, 3.4f, 18.9f, 3.4f, 17.8f)
            close()
        }
    }
    val Chart = icon("Chart") {
        stroke {
            moveTo(4.5f, 20f); verticalLineTo(13f)
            moveTo(9.8f, 20f); verticalLineTo(6.6f)
            moveTo(15.1f, 20f); verticalLineTo(10.6f)
            moveTo(20.4f, 20f); verticalLineTo(4f)
        }
    }
    val Sparkles = icon("Sparkles") {
        stroke {
            moveTo(11f, 3.4f); lineTo(12.8f, 8.6f); lineTo(18f, 10.4f); lineTo(12.8f, 12.2f); lineTo(11f, 17.4f)
            lineTo(9.2f, 12.2f); lineTo(4f, 10.4f); lineTo(9.2f, 8.6f); close()
            moveTo(18.4f, 14.4f); lineTo(19f, 16.4f); lineTo(21f, 17f); lineTo(19f, 17.6f); lineTo(18.4f, 19.6f)
            lineTo(17.8f, 17.6f); lineTo(15.8f, 17f); lineTo(17.8f, 16.4f); close()
        }
    }
    val Import = icon("Import") {
        stroke {
            moveTo(12f, 3.6f); verticalLineTo(13.2f)
            moveTo(8.2f, 9.4f); lineTo(12f, 13.2f); lineTo(15.8f, 9.4f)
            moveTo(4.6f, 14.4f)
            verticalLineTo(18.4f)
            curveTo(4.6f, 19.7f, 5.7f, 20.8f, 7f, 20.8f)
            horizontalLineTo(17f)
            curveTo(18.3f, 20.8f, 19.4f, 19.7f, 19.4f, 18.4f)
            verticalLineTo(14.4f)
        }
    }
    val Users = icon("Users") {
        stroke {
            circle(9f, 8f, 3.6f)
            moveTo(2.6f, 20f)
            curveTo(2.6f, 16.4f, 5.4f, 13.8f, 9f, 13.8f)
            curveTo(12.6f, 13.8f, 15.4f, 16.4f, 15.4f, 20f)
            moveTo(15.6f, 4.7f)
            curveTo(17.4f, 5.1f, 18.7f, 6.7f, 18.7f, 8.6f)
            curveTo(18.7f, 10.5f, 17.4f, 12.1f, 15.6f, 12.5f)
            moveTo(17.8f, 14.2f)
            curveTo(19.8f, 15.2f, 21.2f, 17.4f, 21.4f, 20f)
        }
    }
    val Live = icon("Live") {
        fill { circle(12f, 12f, 2.3f) }
        stroke {
            moveTo(7.8f, 7.8f)
            curveTo(5.5f, 10.1f, 5.5f, 13.9f, 7.8f, 16.2f)
            moveTo(16.2f, 7.8f)
            curveTo(18.5f, 10.1f, 18.5f, 13.9f, 16.2f, 16.2f)
            moveTo(4.9f, 4.9f)
            curveTo(1f, 8.8f, 1f, 15.2f, 4.9f, 19.1f)
            moveTo(19.1f, 4.9f)
            curveTo(23f, 8.8f, 23f, 15.2f, 19.1f, 19.1f)
        }
    }
    val Edit = icon("Edit") {
        stroke {
            moveTo(4f, 20f); lineTo(4.9f, 16.1f); lineTo(16.4f, 4.6f)
            curveTo(17.2f, 3.8f, 18.5f, 3.8f, 19.3f, 4.6f)
            lineTo(19.4f, 4.7f)
            curveTo(20.2f, 5.5f, 20.2f, 6.8f, 19.4f, 7.6f)
            lineTo(7.9f, 19.1f); close()
            moveTo(14.6f, 6.4f); lineTo(17.6f, 9.4f)
        }
    }
    val Delete = icon("Delete") {
        stroke {
            moveTo(4f, 7f); horizontalLineTo(20f)
            moveTo(9.4f, 7f); verticalLineTo(5.2f)
            curveTo(9.4f, 4.5f, 10f, 4f, 10.6f, 4f)
            horizontalLineTo(13.4f)
            curveTo(14f, 4f, 14.6f, 4.5f, 14.6f, 5.2f)
            verticalLineTo(7f)
            moveTo(6.4f, 7f); lineTo(7.2f, 18.8f)
            curveTo(7.3f, 19.9f, 8.2f, 20.8f, 9.3f, 20.8f)
            horizontalLineTo(14.7f)
            curveTo(15.8f, 20.8f, 16.7f, 19.9f, 16.8f, 18.8f)
            lineTo(17.6f, 7f)
            moveTo(10.2f, 11f); verticalLineTo(16.8f)
            moveTo(13.8f, 11f); verticalLineTo(16.8f)
        }
    }
    val Grip = icon("Grip") {
        fill {
            circle(9f, 6f, 1.4f); circle(15f, 6f, 1.4f)
            circle(9f, 12f, 1.4f); circle(15f, 12f, 1.4f)
            circle(9f, 18f, 1.4f); circle(15f, 18f, 1.4f)
        }
    }
    val PlaylistAdd = icon("PlaylistAdd") {
        stroke {
            moveTo(4f, 6.4f); horizontalLineTo(15f)
            moveTo(4f, 11.4f); horizontalLineTo(15f)
            moveTo(4f, 16.4f); horizontalLineTo(10f)
            moveTo(18f, 12.6f); verticalLineTo(19.6f)
            moveTo(14.5f, 16.1f); horizontalLineTo(21.5f)
        }
    }
    val Info = icon("Info") {
        stroke {
            circle(12f, 12f, 8.6f)
            moveTo(12f, 11f); verticalLineTo(16.2f)
            moveTo(12f, 7.8f); lineTo(12f, 8f)
        }
    }
    val Warning = icon("Warning") {
        stroke {
            circle(12f, 12f, 8.6f)
            moveTo(12f, 7.6f); verticalLineTo(12.8f)
            moveTo(12f, 16.1f); lineTo(12f, 16.3f)
        }
    }
    val Sort = icon("Sort") {
        stroke {
            moveTo(4f, 7f); horizontalLineTo(20f)
            moveTo(7f, 12f); horizontalLineTo(17f)
            moveTo(10f, 17f); horizontalLineTo(14f)
        }
    }
    val Replay = icon("Replay") {
        stroke {
            moveTo(4.6f, 12f)
            curveTo(4.6f, 16.1f, 7.9f, 19.4f, 12f, 19.4f)
            curveTo(16.1f, 19.4f, 19.4f, 16.1f, 19.4f, 12f)
            curveTo(19.4f, 8.4f, 16.9f, 5.4f, 13.6f, 4.8f)
            moveTo(4.4f, 5f); verticalLineTo(9.4f); horizontalLineTo(8.8f)
            moveTo(4.9f, 12f); lineTo(4.6f, 9.2f)
        }
    }
    val Forward = icon("Forward") {
        stroke {
            moveTo(19.4f, 12f)
            curveTo(19.4f, 7.9f, 16.1f, 4.6f, 12f, 4.6f)
            curveTo(7.9f, 4.6f, 4.6f, 7.9f, 4.6f, 12f)
            curveTo(4.6f, 15.6f, 7.1f, 18.6f, 10.4f, 19.2f)
            moveTo(19.6f, 5f); verticalLineTo(9.4f); horizontalLineTo(15.2f)
            moveTo(19.1f, 12f); lineTo(19.4f, 9.2f)
        }
    }
    val Note = icon("Note") {
        stroke {
            moveTo(9f, 17.4f); verticalLineTo(5.6f); lineTo(18.6f, 3.8f); verticalLineTo(15.4f)
            circle(6.4f, 17.4f, 2.6f)
            circle(16f, 15.4f, 2.6f)
        }
    }
    val Palette = icon("Palette") {
        stroke {
            moveTo(12f, 3.6f)
            curveTo(7.2f, 3.6f, 3.4f, 7.3f, 3.4f, 12f)
            curveTo(3.4f, 16.7f, 7.2f, 20.4f, 12f, 20.4f)
            curveTo(13.4f, 20.4f, 14.2f, 19.5f, 14.2f, 18.4f)
            curveTo(14.2f, 17.8f, 14f, 17.4f, 14f, 16.9f)
            curveTo(14f, 15.8f, 14.9f, 15f, 16f, 15f)
            horizontalLineTo(17.6f)
            curveTo(19.3f, 15f, 20.6f, 13.7f, 20.6f, 12f)
            curveTo(20.6f, 7.3f, 16.7f, 3.6f, 12f, 3.6f)
            close()
        }
        fill {
            circle(8f, 10.2f, 1.2f)
            circle(12f, 7.8f, 1.2f)
            circle(16f, 9.8f, 1.2f)
        }
    }
    val Cast = icon("Cast") {
        stroke {
            moveTo(4f, 6.4f); horizontalLineTo(20f); verticalLineTo(17.6f); horizontalLineTo(14.4f)
            moveTo(4f, 11.6f)
            curveTo(8.5f, 11.6f, 12f, 15.1f, 12f, 19.6f)
            moveTo(4f, 15.6f)
            curveTo(6.3f, 15.6f, 8f, 17.3f, 8f, 19.6f)
        }
        fill { circle(4.6f, 19.4f, 1.3f) }
    }
    val Cloud = icon("Cloud") {
        stroke {
            moveTo(7.2f, 18.6f)
            curveTo(4.9f, 18.6f, 3.2f, 16.9f, 3.2f, 14.8f)
            curveTo(3.2f, 12.9f, 4.6f, 11.4f, 6.4f, 11.1f)
            curveTo(6.8f, 8.1f, 9.2f, 5.8f, 12.2f, 5.8f)
            curveTo(15f, 5.8f, 17.3f, 7.8f, 17.8f, 10.5f)
            curveTo(19.6f, 10.8f, 20.9f, 12.5f, 20.9f, 14.5f)
            curveTo(20.9f, 16.8f, 19f, 18.6f, 16.8f, 18.6f)
            close()
        }
    }
    val Copy = icon("Copy") {
        stroke {
            moveTo(9f, 9f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(9f); close()
            moveTo(5f, 15f); verticalLineTo(5f); horizontalLineTo(15f)
        }
    }
}

private fun icon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> Unit,
): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    )
    builder.block()
    return builder.build()
}

private fun ImageVector.Builder.stroke(width: Float = 1.9f, builder: PathBuilder.() -> Unit) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = builder,
    )
}

private fun ImageVector.Builder.fill(builder: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Black), pathBuilder = builder)
}

/** Filled glyph with a rounded stroke of the same outline, so corners are never needle-sharp. */
private fun ImageVector.Builder.both(width: Float, builder: PathBuilder.() -> Unit) {
    fill(builder)
    stroke(width, builder)
}

private fun PathBuilder.back() {
    moveTo(19f, 12f)
    horizontalLineTo(5f)
    moveTo(11.5f, 5.5f)
    lineTo(5f, 12f)
    lineTo(11.5f, 18.5f)
}

private fun PathBuilder.heart() {
    moveTo(12f, 20.2f)
    curveTo(11.6f, 20.2f, 11.2f, 20.1f, 10.9f, 19.8f)
    curveTo(6.5f, 16.1f, 3.5f, 13.3f, 3.5f, 9.6f)
    curveTo(3.5f, 6.9f, 5.6f, 5f, 8.2f, 5f)
    curveTo(9.8f, 5f, 11.2f, 5.8f, 12f, 7f)
    curveTo(12.8f, 5.8f, 14.2f, 5f, 15.8f, 5f)
    curveTo(18.4f, 5f, 20.5f, 6.9f, 20.5f, 9.6f)
    curveTo(20.5f, 13.3f, 17.5f, 16.1f, 13.1f, 19.8f)
    curveTo(12.8f, 20.1f, 12.4f, 20.2f, 12f, 20.2f)
    close()
}

private fun PathBuilder.speaker() {
    moveTo(4f, 9.4f); horizontalLineTo(7f)
    lineTo(11.8f, 5.4f); verticalLineTo(18.6f)
    lineTo(7f, 14.6f); horizontalLineTo(4f); close()
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    val k = r * 0.5523f
    moveTo(cx, cy - r)
    curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
    curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
    curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
    close()
}
