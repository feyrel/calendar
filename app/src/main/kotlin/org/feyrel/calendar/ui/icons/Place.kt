package org.feyrel.calendar.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector

internal val Icons.Filled.Place: ImageVector
    get() = _place ?: materialIcon(name = "Filled.Place") {
        materialPath {
            moveTo(12f, 2f)
            curveTo(8.13f, 2f, 5f, 5.13f, 5f, 9f)
            curveToRelative(0f, 5.25f, 7f, 13f, 7f, 13f)
            reflectiveCurveToRelative(7f, -7.75f, 7f, -13f)
            curveToRelative(0f, -3.87f, -3.13f, -7f, -7f, -7f)
            close()
            moveTo(12f, 11.5f)
            curveToRelative(-1.38f, 0f, -2.5f, -1.12f, -2.5f, -2.5f)
            reflectiveCurveToRelative(1.12f, -2.5f, 2.5f, -2.5f)
            reflectiveCurveToRelative(2.5f, 1.12f, 2.5f, 2.5f)
            reflectiveCurveToRelative(-1.12f, 2.5f, -2.5f, 2.5f)
            close()
        }
    }.also { _place = it }

private var _place: ImageVector? = null
