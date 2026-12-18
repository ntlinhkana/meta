package com.kana.meta.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object MetaIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.NonZero,
                pathBuilder = block
            )
        }.build()
    }

    val Home: ImageVector by lazy {
        icon("MetaHome") {
            moveTo(10f, 19f)
            verticalLineToRelative(-5f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(5f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(3f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1f)
            verticalLineToRelative(-7f)
            horizontalLineToRelative(1.7f)
            curveToRelative(0.46f, 0f, 0.68f, -0.57f, 0.33f, -0.87f)
            lineTo(12.67f, 3.6f)
            curveToRelative(-0.38f, -0.34f, -0.96f, -0.34f, -1.34f, 0f)
            lineToRelative(-8.36f, 7.53f)
            curveToRelative(-0.34f, 0.3f, -0.13f, 0.87f, 0.33f, 0.87f)
            horizontalLineTo(5f)
            verticalLineToRelative(7f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(3f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1f)
            close()
        }
    }

    val Search: ImageVector by lazy {
        icon("MetaSearch") {
            moveTo(15.5f, 14f)
            horizontalLineToRelative(-0.79f)
            lineToRelative(-0.28f, -0.27f)
            curveToRelative(1.2f, -1.4f, 1.82f, -3.31f, 1.48f, -5.34f)
            curveToRelative(-0.47f, -2.78f, -2.79f, -5f, -5.59f, -5.34f)
            curveToRelative(-4.23f, -0.52f, -7.79f, 3.04f, -7.27f, 7.27f)
            curveToRelative(0.34f, 2.8f, 2.56f, 5.12f, 5.34f, 5.59f)
            curveToRelative(2.03f, 0.34f, 3.94f, -0.28f, 5.34f, -1.48f)
            lineToRelative(0.27f, 0.28f)
            verticalLineToRelative(0.79f)
            lineToRelative(4.25f, 4.25f)
            curveToRelative(0.41f, 0.41f, 1.08f, 0.41f, 1.49f, 0f)
            curveToRelative(0.41f, -0.41f, 0.41f, -1.08f, 0f, -1.49f)
            lineTo(15.5f, 14f)
            close()
            moveTo(9.5f, 14f)
            curveTo(7.01f, 14f, 5f, 11.99f, 5f, 9.5f)
            reflectiveCurveTo(7.01f, 5f, 9.5f, 5f)
            reflectiveCurveTo(14f, 7.01f, 14f, 9.5f)
            reflectiveCurveTo(11.99f, 14f, 9.5f, 14f)
            close()
        }
    }

    val Favorite: ImageVector by lazy {
        icon("MetaFavorite") {
            moveTo(13.35f, 20.13f)
            curveToRelative(-0.76f, 0.69f, -1.93f, 0.69f, -2.69f, -0.01f)
            lineToRelative(-0.11f, -0.1f)
            curveTo(5.3f, 15.27f, 1.87f, 12.16f, 2f, 8.28f)
            curveToRelative(0.06f, -1.7f, 0.93f, -3.33f, 2.34f, -4.29f)
            curveToRelative(2.64f, -1.8f, 5.9f, -0.96f, 7.66f, 1.1f)
            curveToRelative(1.76f, -2.06f, 5.02f, -2.91f, 7.66f, -1.1f)
            curveToRelative(1.41f, 0.96f, 2.28f, 2.59f, 2.34f, 4.29f)
            curveToRelative(0.14f, 3.88f, -3.3f, 6.99f, -8.55f, 11.76f)
            lineToRelative(-0.1f, 0.09f)
            close()
        }
    }

    val PlayArrow: ImageVector by lazy {
        icon("MetaPlayArrow") {
            moveTo(8f, 6.82f)
            verticalLineToRelative(10.36f)
            curveToRelative(0f, 0.79f, 0.87f, 1.27f, 1.54f, 0.84f)
            lineToRelative(8.14f, -5.18f)
            curveToRelative(0.62f, -0.39f, 0.62f, -1.29f, 0f, -1.69f)
            lineTo(9.54f, 5.98f)
            curveTo(8.87f, 5.55f, 8f, 6.03f, 8f, 6.82f)
            close()
        }
    }

    val LightMode: ImageVector by lazy {
        icon("MetaLightMode") {
            moveTo(12f, 7f)
            curveToRelative(-2.76f, 0f, -5f, 2.24f, -5f, 5f)
            reflectiveCurveToRelative(2.24f, 5f, 5f, 5f)
            reflectiveCurveToRelative(5f, -2.24f, 5f, -5f)
            reflectiveCurveToRelative(-2.24f, -5f, -5f, -5f)
            close()
            moveTo(2f, 13f)
            horizontalLineToRelative(2f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1f)
            reflectiveCurveToRelative(-0.45f, -1f, -1f, -1f)
            horizontalLineTo(2f)
            curveToRelative(-0.55f, 0f, -1f, 0.45f, -1f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            close()
            moveTo(20f, 13f)
            horizontalLineToRelative(2f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1f)
            reflectiveCurveToRelative(-0.45f, -1f, -1f, -1f)
            horizontalLineToRelative(-2f)
            curveToRelative(-0.55f, 0f, -1f, 0.45f, -1f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            close()
            moveTo(11f, 2f)
            verticalLineToRelative(2f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1f)
            verticalLineTo(2f)
            curveToRelative(0f, -0.55f, -0.45f, -1f, -1f, -1f)
            reflectiveCurveToRelative(-1f, 0.45f, -1f, 1f)
            close()
            moveTo(11f, 20f)
            verticalLineToRelative(2f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1f)
            verticalLineToRelative(-2f)
            curveToRelative(0f, -0.55f, -0.45f, -1f, -1f, -1f)
            reflectiveCurveToRelative(-1f, 0.45f, -1f, 1f)
            close()
            moveTo(5.99f, 4.58f)
            curveToRelative(-0.39f, -0.39f, -1.03f, -0.39f, -1.41f, 0f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.03f, 0f, 1.41f)
            lineToRelative(1.06f, 1.06f)
            curveToRelative(0.39f, 0.39f, 1.03f, 0.39f, 1.41f, 0f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0f, -1.41f)
            lineTo(5.99f, 4.58f)
            close()
            moveTo(18.36f, 16.95f)
            curveToRelative(-0.39f, -0.39f, -1.03f, -0.39f, -1.41f, 0f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.03f, 0f, 1.41f)
            lineToRelative(1.06f, 1.06f)
            curveToRelative(0.39f, 0.39f, 1.03f, 0.39f, 1.41f, 0f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0f, -1.41f)
            lineToRelative(-1.06f, -1.06f)
            close()
            moveTo(19.42f, 5.99f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0f, -1.41f)
            curveToRelative(-0.39f, -0.39f, -1.03f, -0.39f, -1.41f, 0f)
            lineToRelative(-1.06f, 1.06f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.03f, 0f, 1.41f)
            reflectiveCurveToRelative(1.03f, 0.39f, 1.41f, 0f)
            lineToRelative(1.06f, -1.06f)
            close()
            moveTo(7.05f, 18.36f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0f, -1.41f)
            curveToRelative(-0.39f, -0.39f, -1.03f, -0.39f, -1.41f, 0f)
            lineToRelative(-1.06f, 1.06f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.03f, 0f, 1.41f)
            reflectiveCurveToRelative(1.03f, 0.39f, 1.41f, 0f)
            lineToRelative(1.06f, -1.06f)
            close()
        }
    }

    val DarkMode: ImageVector by lazy {
        icon("MetaDarkMode") {
            moveTo(11.01f, 3.05f)
            curveTo(6.51f, 3.54f, 3f, 7.36f, 3f, 12f)
            curveToRelative(0f, 4.97f, 4.03f, 9f, 9f, 9f)
            curveToRelative(4.63f, 0f, 8.45f, -3.5f, 8.95f, -8.01f)
            curveToRelative(0.09f, -0.71f, -0.53f, -1.25f, -1.22f, -1.08f)
            curveToRelative(-0.6f, 0.15f, -1.23f, 0.22f, -1.89f, 0.16f)
            curveToRelative(-3.16f, -0.27f, -5.67f, -2.86f, -5.82f, -6.03f)
            curveToRelative(-0.04f, -0.66f, 0.03f, -1.29f, 0.19f, -1.89f)
            curveToRelative(0.18f, -0.69f, -0.37f, -1.31f, -1.2f, -1.1f)
            close()
        }
    }

    val Contrast: ImageVector by lazy {
        icon("MetaContrast") {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(13f, 19.93f)
            verticalLineTo(4.07f)
            curveToRelative(3.95f, 0.49f, 7f, 3.85f, 7f, 7.93f)
            reflectiveCurveToRelative(-3.05f, 7.44f, -7f, 7.93f)
            close()
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("MetaShuffle") {
            moveTo(10.59f, 9.17f)
            lineTo(5.41f, 4f)
            lineTo(4f, 5.41f)
            lineToRelative(5.17f, 5.17f)
            lineToRelative(1.42f, -1.41f)
            close()
            moveTo(14.5f, 4f)
            lineToRelative(2.04f, 2.04f)
            lineTo(4f, 18.59f)
            lineTo(5.41f, 20f)
            lineTo(17.96f, 7.46f)
            lineTo(20f, 9.5f)
            verticalLineTo(4f)
            horizontalLineToRelative(-5.5f)
            close()
            moveTo(14.83f, 13.41f)
            lineToRelative(-1.41f, 1.41f)
            lineToRelative(3.13f, 3.13f)
            lineTo(14.5f, 20f)
            horizontalLineTo(20f)
            verticalLineToRelative(-5.5f)
            lineToRelative(-2.04f, 2.04f)
            lineToRelative(-3.13f, -3.13f)
            close()
        }
    }

    val History: ImageVector by lazy {
        icon("MetaHistory") {
            moveTo(13f, 3f)
            curveToRelative(-4.97f, 0f, -9f, 4.03f, -9f, 9f)
            horizontalLineTo(1f)
            lineToRelative(3.89f, 3.89f)
            lineToRelative(0.07f, 0.14f)
            lineTo(9f, 12f)
            horizontalLineTo(6f)
            curveToRelative(0f, -3.87f, 3.13f, -7f, 7f, -7f)
            reflectiveCurveToRelative(7f, 3.13f, 7f, 7f)
            reflectiveCurveToRelative(-3.13f, 7f, -7f, 7f)
            curveToRelative(-1.93f, 0f, -3.68f, -0.79f, -4.94f, -2.06f)
            lineToRelative(-1.42f, 1.42f)
            curveTo(8.27f, 19.99f, 10.51f, 21f, 13f, 21f)
            curveToRelative(4.97f, 0f, 9f, -4.03f, 9f, -9f)
            reflectiveCurveToRelative(-4.03f, -9f, -9f, -9f)
            close()
            moveTo(12f, 8f)
            verticalLineToRelative(5f)
            lineToRelative(4.28f, 2.54f)
            lineToRelative(0.72f, -1.21f)
            lineToRelative(-3.5f, -2.08f)
            verticalLineTo(8f)
            horizontalLineTo(12f)
            close()
        }
    }

    val BookmarkBorder: ImageVector by lazy {
        icon("MetaBookmarkBorder") {
            moveTo(17f, 3f)
            horizontalLineTo(7f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(16f)
            lineToRelative(7f, -3f)
            lineToRelative(7f, 3f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(17f, 18f)
            lineToRelative(-5f, -2.18f)
            lineTo(7f, 18f)
            verticalLineTo(5f)
            horizontalLineToRelative(10f)
            verticalLineToRelative(13f)
            close()
        }
    }

    val Edit: ImageVector by lazy {
        icon("MetaEdit") {
            moveTo(3f, 17.46f)
            verticalLineToRelative(3.04f)
            curveToRelative(0f, 0.28f, 0.22f, 0.5f, 0.5f, 0.5f)
            horizontalLineToRelative(3.04f)
            curveToRelative(0.13f, 0f, 0.26f, -0.05f, 0.35f, -0.15f)
            lineTo(17.81f, 9.94f)
            lineToRelative(-3.75f, -3.75f)
            lineTo(3.15f, 17.1f)
            curveToRelative(-0.1f, 0.1f, -0.15f, 0.22f, -0.15f, 0.36f)
            close()
            moveTo(20.71f, 7.04f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0f, -1.41f)
            lineToRelative(-2.34f, -2.34f)
            curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0f)
            lineToRelative(-1.83f, 1.83f)
            lineToRelative(3.75f, 3.75f)
            lineToRelative(1.83f, -1.83f)
            close()
        }
    }

    val Explore: ImageVector by lazy {
        icon("MetaExplore") {
            moveTo(12f, 10.9f)
            curveToRelative(-0.61f, 0f, -1.1f, 0.49f, -1.1f, 1.1f)
            reflectiveCurveToRelative(0.49f, 1.1f, 1.1f, 1.1f)
            curveToRelative(0.61f, 0f, 1.1f, -0.49f, 1.1f, -1.1f)
            reflectiveCurveToRelative(-0.49f, -1.1f, -1.1f, -1.1f)
            close()
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(14.19f, 14.19f)
            lineTo(6f, 18f)
            lineToRelative(3.81f, -8.19f)
            lineTo(18f, 6f)
            lineToRelative(-3.81f, 8.19f)
            close()
        }
    }

    val AutoAwesomeMosaic: ImageVector by lazy {
        icon("MetaAutoAwesomeMosaic") {
            moveTo(3f, 5f)
            verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.89f, 2f, 2f, 2f)
            horizontalLineToRelative(6f)
            verticalLineTo(3f)
            horizontalLineTo(5f)
            curveToRelative(-1.11f, 0f, -2f, 0.9f, -2f, 2f)
            close()
            moveTo(19f, 3f)
            horizontalLineToRelative(-6f)
            verticalLineToRelative(8f)
            horizontalLineToRelative(8f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(13f, 21f)
            horizontalLineToRelative(6f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineToRelative(-6f)
            horizontalLineToRelative(-8f)
            verticalLineToRelative(8f)
            close()
        }
    }

    val FolderZip: ImageVector by lazy {
        icon("MetaFolderZip") {
            moveTo(20f, 6f)
            horizontalLineToRelative(-8f)
            lineToRelative(-1.41f, -1.41f)
            curveTo(10.21f, 4.21f, 9.7f, 4f, 9.17f, 4f)
            horizontalLineTo(4f)
            curveToRelative(-1.1f, 0f, -1.99f, 0.9f, -1.99f, 2f)
            lineTo(2f, 18f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(16f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(8f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(18f, 12f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineTo(8f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(2f)
            close()
        }
    }

    val NorthWest: ImageVector by lazy {
        icon("MetaNorthWest") {
            moveTo(5f, 15f)
            horizontalLineToRelative(2f)
            verticalLineTo(8.41f)
            lineTo(18.59f, 20f)
            lineTo(20f, 18.59f)
            lineTo(8.41f, 7f)
            horizontalLineTo(15f)
            verticalLineTo(5f)
            horizontalLineTo(5f)
            verticalLineToRelative(10f)
            close()
        }
    }

    val CheckCircle: ImageVector by lazy {
        icon("MetaCheckCircle") {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(10f, 17f)
            lineToRelative(-5f, -5f)
            lineToRelative(1.41f, -1.41f)
            lineTo(10f, 14.17f)
            lineToRelative(7.59f, -7.59f)
            lineTo(19f, 8f)
            lineToRelative(-9f, 9f)
            close()
        }
    }

    val RadioButtonUnchecked: ImageVector by lazy {
        icon("MetaRadioButtonUnchecked") {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-4.42f, 0f, -8f, -3.58f, -8f, -8f)
            reflectiveCurveToRelative(3.58f, -8f, 8f, -8f)
            reflectiveCurveToRelative(8f, 3.58f, 8f, 8f)
            reflectiveCurveToRelative(-3.58f, 8f, -8f, 8f)
            close()
        }
    }

    val ViewCarousel: ImageVector by lazy {
        icon("MetaViewCarousel") {
            moveTo(2f, 7f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(10f)
            horizontalLineTo(2f)
            close()
            moveTo(7f, 19f)
            horizontalLineToRelative(10f)
            verticalLineTo(5f)
            horizontalLineTo(7f)
            close()
            moveTo(18f, 7f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(10f)
            horizontalLineToRelative(-4f)
            close()
        }
    }

    val ViewDay: ImageVector by lazy {
        icon("MetaViewDay") {
            moveTo(2f, 21f)
            horizontalLineToRelative(19f)
            verticalLineToRelative(-3f)
            horizontalLineTo(2f)
            verticalLineToRelative(3f)
            close()
            moveTo(20f, 8f)
            horizontalLineTo(3f)
            curveToRelative(-0.55f, 0f, -1f, 0.45f, -1f, 1f)
            verticalLineToRelative(6f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(17f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1f)
            verticalLineTo(9f)
            curveToRelative(0f, -0.55f, -0.45f, -1f, -1f, -1f)
            close()
            moveTo(2f, 3f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(19f)
            verticalLineTo(3f)
            horizontalLineTo(2f)
            close()
        }
    }

    val ViewStream: ImageVector by lazy {
        icon("MetaViewStream") {
            moveTo(4f, 18f)
            horizontalLineToRelative(17f)
            verticalLineToRelative(-6f)
            horizontalLineTo(4f)
            verticalLineToRelative(6f)
            close()
            moveTo(4f, 5f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(17f)
            verticalLineTo(5f)
            horizontalLineTo(4f)
            close()
        }
    }

    val PushPin: ImageVector by lazy {
        icon("MetaPushPin") {
            moveTo(16f, 12f)
            verticalLineTo(4f)
            horizontalLineToRelative(1f)
            verticalLineTo(2f)
            horizontalLineTo(7f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(1f)
            verticalLineToRelative(8f)
            lineToRelative(-2f, 2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(5.2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(1.6f)
            verticalLineToRelative(-6f)
            horizontalLineTo(18f)
            verticalLineToRelative(-2f)
            lineToRelative(-2f, -2f)
            close()
        }
    }

    val Undo: ImageVector by lazy {
        icon("MetaUndo") {
            moveTo(12.5f, 8f)
            curveToRelative(-2.65f, 0f, -5.05f, 0.99f, -6.9f, 2.6f)
            lineTo(2f, 7f)
            verticalLineToRelative(9f)
            horizontalLineToRelative(9f)
            lineToRelative(-3.62f, -3.62f)
            curveToRelative(1.39f, -1.16f, 3.16f, -1.88f, 5.12f, -1.88f)
            curveToRelative(3.54f, 0f, 6.55f, 2.31f, 7.6f, 5.5f)
            lineToRelative(2.37f, -0.78f)
            curveTo(21.08f, 11.03f, 17.15f, 8f, 12.5f, 8f)
            close()
        }
    }

    val Redo: ImageVector by lazy {
        icon("MetaRedo") {
            moveTo(18.4f, 10.6f)
            curveTo(16.55f, 8.99f, 14.15f, 8f, 11.5f, 8f)
            curveToRelative(-4.65f, 0f, -8.58f, 3.03f, -9.96f, 7.22f)
            lineTo(3.9f, 16f)
            curveToRelative(1.05f, -3.19f, 4.05f, -5.5f, 7.6f, -5.5f)
            curveToRelative(1.95f, 0f, 3.73f, 0.72f, 5.12f, 1.88f)
            lineTo(13f, 16f)
            horizontalLineToRelative(9f)
            verticalLineTo(7f)
            lineToRelative(-3.6f, 3.6f)
            close()
        }
    }

    val Tune: ImageVector by lazy {
        icon("MetaTune") {
            moveTo(3f, 17f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(-2f)
            horizontalLineTo(3f)
            close()
            moveTo(3f, 5f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            verticalLineTo(5f)
            horizontalLineTo(3f)
            close()
            moveTo(13f, 21f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(2f)
            close()
            moveTo(7f, 9f)
            verticalLineToRelative(2f)
            horizontalLineTo(3f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2f)
            verticalLineTo(9f)
            horizontalLineTo(7f)
            close()
            moveTo(21f, 13f)
            verticalLineToRelative(-2f)
            horizontalLineTo(11f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            close()
            moveTo(15f, 9f)
            horizontalLineToRelative(2f)
            verticalLineTo(7f)
            horizontalLineToRelative(4f)
            verticalLineTo(5f)
            horizontalLineToRelative(-4f)
            verticalLineTo(3f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            close()
        }
    }

    val Pause: ImageVector by lazy {
        icon("MetaPause") {
            moveTo(6f, 19f)
            horizontalLineToRelative(4f)
            verticalLineTo(5f)
            horizontalLineTo(6f)
            verticalLineToRelative(14f)
            close()
            moveTo(14f, 5f)
            verticalLineToRelative(14f)
            horizontalLineToRelative(4f)
            verticalLineTo(5f)
            horizontalLineToRelative(-4f)
            close()
        }
    }

    val ExpandMore: ImageVector by lazy {
        icon("MetaExpandMore") {
            moveTo(16.59f, 8.59f)
            lineTo(12f, 13.17f)
            lineTo(7.41f, 8.59f)
            lineTo(6f, 10f)
            lineToRelative(6f, 6f)
            lineToRelative(6f, -6f)
            close()
        }
    }

    val ExpandLess: ImageVector by lazy {
        icon("MetaExpandLess") {
            moveTo(12f, 8f)
            lineToRelative(-6f, 6f)
            lineToRelative(1.41f, 1.41f)
            lineTo(12f, 10.83f)
            lineToRelative(4.59f, 4.58f)
            lineTo(18f, 14f)
            close()
        }
    }

    val VerticalAlignTop: ImageVector by lazy {
        icon("MetaVerticalAlignTop") {
            moveTo(8f, 11f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(10f)
            horizontalLineToRelative(2f)
            verticalLineTo(11f)
            horizontalLineToRelative(3f)
            lineToRelative(-4f, -4f)
            lineToRelative(-4f, 4f)
            close()
            moveTo(4f, 3f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(16f)
            verticalLineTo(3f)
            horizontalLineTo(4f)
            close()
        }
    }

    val Send: ImageVector by lazy {
        icon("MetaSend") {
            moveTo(2.01f, 21f)
            lineTo(23f, 12f)
            lineTo(2.01f, 3f)
            lineTo(2f, 10f)
            lineToRelative(15f, 2f)
            lineToRelative(-15f, 2f)
            close()
        }
    }
}
