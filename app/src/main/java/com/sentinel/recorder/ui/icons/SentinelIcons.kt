package com.sentinel.recorder.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Crisp 24x24 Lucide-style stroke vector icons (1.8dp stroke, rounded caps & joins).
 * Replaces all raw emoji glyphs across the app for cohesive, sharp rendering on every Android DPI.
 */
object SentinelIcons {

    private fun strokeIcon(
        name: String,
        strokeWidth: Float = 1.85f,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }.build()

    val Mic: ImageVector by lazy {
        strokeIcon("Mic") {
            // Capsule
            moveTo(12f, 2f)
            arcTo(3f, 3f, 0f, false, false, 9f, 5f)
            verticalLineTo(12f)
            arcTo(3f, 3f, 0f, false, false, 15f, 12f)
            verticalLineTo(5f)
            arcTo(3f, 3f, 0f, false, false, 12f, 2f)
            close()
            // Stand arc
            moveTo(19f, 10f)
            verticalLineTo(12f)
            arcTo(7f, 7f, 0f, false, true, 5f, 12f)
            verticalLineTo(10f)
            // Stem & base
            moveTo(12f, 19f)
            verticalLineTo(22f)
            moveTo(8f, 22f)
            horizontalLineTo(16f)
        }
    }

    val StopSquare: ImageVector by lazy {
        ImageVector.Builder(
            name = "StopSquare",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                stroke = null,
            ) {
                moveTo(7f, 5f)
                horizontalLineTo(17f)
                arcTo(2f, 2f, 0f, false, true, 19f, 7f)
                verticalLineTo(17f)
                arcTo(2f, 2f, 0f, false, true, 17f, 19f)
                horizontalLineTo(7f)
                arcTo(2f, 2f, 0f, false, true, 5f, 17f)
                verticalLineTo(7f)
                arcTo(2f, 2f, 0f, false, true, 7f, 5f)
                close()
            }
        }.build()
    }

    val Calendar: ImageVector by lazy {
        strokeIcon("Calendar") {
            moveTo(8f, 2f)
            verticalLineTo(6f)
            moveTo(16f, 2f)
            verticalLineTo(6f)
            moveTo(3f, 10f)
            horizontalLineTo(21f)
            moveTo(5f, 4f)
            horizontalLineTo(19f)
            arcTo(2f, 2f, 0f, false, true, 21f, 6f)
            verticalLineTo(20f)
            arcTo(2f, 2f, 0f, false, true, 19f, 22f)
            horizontalLineTo(5f)
            arcTo(2f, 2f, 0f, false, true, 3f, 20f)
            verticalLineTo(6f)
            arcTo(2f, 2f, 0f, false, true, 5f, 4f)
            close()
        }
    }

    val BarChart: ImageVector by lazy {
        strokeIcon("BarChart") {
            moveTo(3f, 20f)
            horizontalLineTo(21f)
            moveTo(7f, 20f)
            verticalLineTo(12f)
            moveTo(12f, 20f)
            verticalLineTo(6f)
            moveTo(17f, 20f)
            verticalLineTo(9f)
        }
    }

    val Sliders: ImageVector by lazy {
        strokeIcon("Sliders") {
            moveTo(4f, 6f)
            horizontalLineTo(20f)
            moveTo(4f, 12f)
            horizontalLineTo(20f)
            moveTo(4f, 18f)
            horizontalLineTo(20f)
            moveTo(9f, 4f)
            verticalLineTo(8f)
            moveTo(15f, 10f)
            verticalLineTo(14f)
            moveTo(11f, 16f)
            verticalLineTo(20f)
        }
    }

    val Share: ImageVector by lazy {
        strokeIcon("Share") {
            moveTo(12f, 3f)
            verticalLineTo(15f)
            moveTo(7f, 8f)
            lineTo(12f, 3f)
            lineTo(17f, 8f)
            moveTo(4f, 15f)
            verticalLineTo(19f)
            arcTo(2f, 2f, 0f, false, false, 6f, 21f)
            horizontalLineTo(18f)
            arcTo(2f, 2f, 0f, false, false, 20f, 19f)
            verticalLineTo(15f)
        }
    }

    val Sun: ImageVector by lazy {
        strokeIcon("Sun") {
            moveTo(12f, 8f)
            arcTo(4f, 4f, 0f, true, false, 12f, 16f)
            arcTo(4f, 4f, 0f, true, false, 12f, 8f)
            close()
            moveTo(12f, 2f)
            verticalLineTo(4f)
            moveTo(12f, 20f)
            verticalLineTo(22f)
            moveTo(4.93f, 4.93f)
            lineTo(6.34f, 6.34f)
            moveTo(17.66f, 17.66f)
            lineTo(19.07f, 19.07f)
            moveTo(2f, 12f)
            horizontalLineTo(4f)
            moveTo(20f, 12f)
            horizontalLineTo(22f)
            moveTo(4.93f, 19.07f)
            lineTo(6.34f, 17.66f)
            moveTo(17.66f, 6.34f)
            lineTo(19.07f, 4.93f)
        }
    }

    val Moon: ImageVector by lazy {
        strokeIcon("Moon") {
            moveTo(20.5f, 14.5f)
            arcTo(8.5f, 8.5f, 0f, true, true, 9.5f, 3.5f)
            arcTo(6.8f, 6.8f, 0f, false, false, 20.5f, 14.5f)
            close()
        }
    }

    val Play: ImageVector by lazy {
        ImageVector.Builder(
            name = "Play",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                stroke = null,
            ) {
                moveTo(7f, 5f)
                lineTo(19f, 12f)
                lineTo(7f, 19f)
                close()
            }
        }.build()
    }

    val Pause: ImageVector by lazy {
        ImageVector.Builder(
            name = "Pause",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                stroke = null,
            ) {
                moveTo(6f, 5f)
                horizontalLineTo(10f)
                verticalLineTo(19f)
                horizontalLineTo(6f)
                close()
                moveTo(14f, 5f)
                horizontalLineTo(18f)
                verticalLineTo(19f)
                horizontalLineTo(14f)
                close()
            }
        }.build()
    }

    val Tag: ImageVector by lazy {
        strokeIcon("Tag") {
            moveTo(12f, 2f)
            horizontalLineTo(4f)
            arcTo(2f, 2f, 0f, false, false, 2f, 4f)
            verticalLineTo(12f)
            lineTo(11.3f, 21.3f)
            arcTo(2f, 2f, 0f, false, false, 14.1f, 21.3f)
            lineTo(21.3f, 14.1f)
            arcTo(2f, 2f, 0f, false, false, 21.3f, 11.3f)
            lineTo(12f, 2f)
            close()
            moveTo(7f, 7f)
            horizontalLineTo(7.01f)
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            moveTo(11f, 4f)
            arcTo(7f, 7f, 0f, true, false, 11f, 18f)
            arcTo(7f, 7f, 0f, true, false, 11f, 4f)
            close()
            moveTo(20f, 20f)
            lineTo(16.2f, 16.2f)
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(18f, 6f)
            lineTo(6f, 18f)
            moveTo(6f, 6f)
            lineTo(18f, 18f)
        }
    }

    val ChevronLeft: ImageVector by lazy {
        strokeIcon("ChevronLeft") {
            moveTo(15f, 18f)
            lineTo(9f, 12f)
            lineTo(15f, 6f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            moveTo(9f, 18f)
            lineTo(15f, 12f)
            lineTo(9f, 6f)
        }
    }

    val Layers: ImageVector by lazy {
        strokeIcon("Layers") {
            moveTo(12f, 3f)
            lineTo(2f, 8.5f)
            lineTo(12f, 14f)
            lineTo(22f, 8.5f)
            close()
            moveTo(2f, 13.5f)
            lineTo(12f, 19f)
            lineTo(22f, 13.5f)
            moveTo(2f, 17.5f)
            lineTo(12f, 23f)
            lineTo(22f, 17.5f)
        }
    }

    val ListLines: ImageVector by lazy {
        strokeIcon("ListLines") {
            moveTo(8f, 6f)
            horizontalLineTo(21f)
            moveTo(8f, 12f)
            horizontalLineTo(21f)
            moveTo(8f, 18f)
            horizontalLineTo(21f)
            moveTo(3f, 6f)
            horizontalLineTo(3.01f)
            moveTo(3f, 12f)
            horizontalLineTo(3.01f)
            moveTo(3f, 18f)
            horizontalLineTo(3.01f)
        }
    }

    val Cpu: ImageVector by lazy {
        strokeIcon("Cpu") {
            moveTo(6f, 6f)
            horizontalLineTo(18f)
            verticalLineTo(18f)
            horizontalLineTo(6f)
            close()
            moveTo(9f, 9f)
            horizontalLineTo(15f)
            verticalLineTo(15f)
            horizontalLineTo(9f)
            close()
            moveTo(9f, 2f)
            verticalLineTo(6f)
            moveTo(15f, 2f)
            verticalLineTo(6f)
            moveTo(9f, 18f)
            verticalLineTo(22f)
            moveTo(15f, 18f)
            verticalLineTo(22f)
            moveTo(2f, 9f)
            horizontalLineTo(6f)
            moveTo(2f, 15f)
            horizontalLineTo(6f)
            moveTo(18f, 9f)
            horizontalLineTo(22f)
            moveTo(18f, 15f)
            horizontalLineTo(22f)
        }
    }

    val HardDrive: ImageVector by lazy {
        strokeIcon("HardDrive") {
            moveTo(3f, 14f)
            horizontalLineTo(21f)
            verticalLineTo(20f)
            horizontalLineTo(3f)
            close()
            moveTo(3f, 14f)
            lineTo(6.5f, 5f)
            horizontalLineTo(17.5f)
            lineTo(21f, 14f)
            moveTo(7f, 17f)
            horizontalLineTo(7.01f)
            moveTo(11f, 17f)
            horizontalLineTo(11.01f)
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            moveTo(21f, 12f)
            arcTo(9f, 9f, 0f, true, true, 18.36f, 5.64f)
            moveTo(21f, 3f)
            verticalLineTo(8f)
            horizontalLineTo(16f)
        }
    }

    val Trash: ImageVector by lazy {
        strokeIcon("Trash") {
            moveTo(3f, 6f)
            horizontalLineTo(21f)
            moveTo(8f, 6f)
            verticalLineTo(4f)
            horizontalLineTo(16f)
            verticalLineTo(6f)
            moveTo(6f, 6f)
            verticalLineTo(20f)
            arcTo(2f, 2f, 0f, false, false, 8f, 22f)
            horizontalLineTo(16f)
            arcTo(2f, 2f, 0f, false, false, 18f, 20f)
            verticalLineTo(6f)
            moveTo(10f, 11f)
            verticalLineTo(17f)
            moveTo(14f, 11f)
            verticalLineTo(17f)
        }
    }

    val AlertTriangle: ImageVector by lazy {
        strokeIcon("AlertTriangle") {
            moveTo(10.3f, 3.86f)
            lineTo(1.82f, 18f)
            arcTo(2f, 2f, 0f, false, false, 3.54f, 21f)
            horizontalLineTo(20.46f)
            arcTo(2f, 2f, 0f, false, false, 22.18f, 18f)
            lineTo(13.7f, 3.86f)
            arcTo(2f, 2f, 0f, false, false, 10.3f, 3.86f)
            close()
            moveTo(12f, 9f)
            verticalLineTo(13f)
            moveTo(12f, 17f)
            horizontalLineTo(12.01f)
        }
    }

    val Battery: ImageVector by lazy {
        strokeIcon("Battery") {
            moveTo(2f, 7f)
            horizontalLineTo(18f)
            arcTo(2f, 2f, 0f, false, true, 20f, 9f)
            verticalLineTo(15f)
            arcTo(2f, 2f, 0f, false, true, 18f, 17f)
            horizontalLineTo(2f)
            close()
            moveTo(22f, 10f)
            verticalLineTo(14f)
        }
    }

    val Clock: ImageVector by lazy {
        strokeIcon("Clock") {
            moveTo(12f, 3f)
            arcTo(9f, 9f, 0f, true, false, 12f, 21f)
            arcTo(9f, 9f, 0f, true, false, 12f, 3f)
            close()
            moveTo(12f, 7f)
            verticalLineTo(12f)
            lineTo(15.5f, 14f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            moveTo(4f, 12.5f)
            lineTo(9.5f, 18f)
            lineTo(20f, 6.5f)
        }
    }

    val ArrowLeft: ImageVector by lazy {
        strokeIcon("ArrowLeft") {
            moveTo(19f, 12f)
            horizontalLineTo(5f)
            moveTo(12f, 19f)
            lineTo(5f, 12f)
            lineTo(12f, 5f)
        }
    }

    val Users: ImageVector by lazy {
        strokeIcon("Users") {
            moveTo(16f, 21f)
            verticalLineTo(19f)
            arcTo(4f, 4f, 0f, false, false, 12f, 15f)
            horizontalLineTo(6f)
            arcTo(4f, 4f, 0f, false, false, 2f, 19f)
            verticalLineTo(21f)
            moveTo(9f, 3f)
            arcTo(4f, 4f, 0f, true, false, 9f, 11f)
            arcTo(4f, 4f, 0f, true, false, 9f, 3f)
            close()
            moveTo(22f, 21f)
            verticalLineTo(19f)
            arcTo(4f, 4f, 0f, false, false, 19f, 15.13f)
            moveTo(16f, 3.13f)
            arcTo(4f, 4f, 0f, false, true, 16f, 10.87f)
        }
    }

    val Folder: ImageVector by lazy {
        strokeIcon("Folder") {
            moveTo(20f, 20f)
            arcTo(2f, 2f, 0f, false, false, 22f, 18f)
            verticalLineTo(8f)
            arcTo(2f, 2f, 0f, false, false, 20f, 6f)
            horizontalLineTo(12.1f)
            arcTo(2f, 2f, 0f, false, true, 10.4f, 5.1f)
            lineTo(9.6f, 3.9f)
            arcTo(2f, 2f, 0f, false, false, 7.9f, 3f)
            horizontalLineTo(4f)
            arcTo(2f, 2f, 0f, false, false, 2f, 5f)
            verticalLineTo(18f)
            arcTo(2f, 2f, 0f, false, false, 4f, 20f)
            close()
        }
    }

    val FileText: ImageVector by lazy {
        strokeIcon("FileText") {
            moveTo(14f, 2f)
            horizontalLineTo(6f)
            arcTo(2f, 2f, 0f, false, false, 4f, 4f)
            verticalLineTo(20f)
            arcTo(2f, 2f, 0f, false, false, 6f, 22f)
            horizontalLineTo(18f)
            arcTo(2f, 2f, 0f, false, false, 20f, 20f)
            verticalLineTo(8f)
            close()
            moveTo(14f, 2f)
            verticalLineTo(8f)
            horizontalLineTo(20f)
            moveTo(8f, 13f)
            horizontalLineTo(16f)
            moveTo(8f, 17f)
            horizontalLineTo(13f)
            moveTo(8f, 9f)
            horizontalLineTo(10f)
        }
    }

    val ExternalLink: ImageVector by lazy {
        strokeIcon("ExternalLink") {
            moveTo(15f, 3f)
            horizontalLineTo(21f)
            verticalLineTo(9f)
            moveTo(10f, 14f)
            lineTo(21f, 3f)
            moveTo(18f, 13f)
            verticalLineTo(19f)
            arcTo(2f, 2f, 0f, false, true, 16f, 21f)
            horizontalLineTo(5f)
            arcTo(2f, 2f, 0f, false, true, 3f, 19f)
            verticalLineTo(8f)
            arcTo(2f, 2f, 0f, false, true, 5f, 6f)
            horizontalLineTo(11f)
        }
    }

    val Copy: ImageVector by lazy {
        strokeIcon("Copy") {
            moveTo(9f, 9f)
            horizontalLineTo(20f)
            arcTo(2f, 2f, 0f, false, true, 22f, 11f)
            verticalLineTo(20f)
            arcTo(2f, 2f, 0f, false, true, 20f, 22f)
            horizontalLineTo(11f)
            arcTo(2f, 2f, 0f, false, true, 9f, 20f)
            verticalLineTo(9f)
            close()
            moveTo(5f, 15f)
            horizontalLineTo(4f)
            arcTo(2f, 2f, 0f, false, true, 2f, 13f)
            verticalLineTo(4f)
            arcTo(2f, 2f, 0f, false, true, 4f, 2f)
            horizontalLineTo(13f)
            arcTo(2f, 2f, 0f, false, true, 15f, 4f)
            verticalLineTo(5f)
        }
    }

    val Edit: ImageVector by lazy {
        strokeIcon("Edit") {
            moveTo(12f, 20f)
            horizontalLineTo(21f)
            moveTo(16.5f, 3.5f)
            arcTo(2.12f, 2.12f, 0f, false, true, 19.5f, 6.5f)
            lineTo(7f, 19f)
            lineTo(3f, 20f)
            lineTo(4f, 16f)
            close()
        }
    }
}
