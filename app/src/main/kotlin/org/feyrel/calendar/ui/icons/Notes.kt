package org.feyrel.calendar.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector

internal val Icons.Filled.Notes: ImageVector
    get() = _notes ?: materialIcon(name = "Filled.Notes") {
        materialPath {
            moveTo(3f, 18f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(-2f)
            horizontalLineTo(3f)
            verticalLineToRelative(2f)
            close()
            moveTo(3f, 6f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(18f)
            verticalLineTo(6f)
            horizontalLineTo(3f)
            close()
            moveTo(3f, 13f)
            horizontalLineToRelative(18f)
            verticalLineToRelative(-2f)
            horizontalLineTo(3f)
            verticalLineToRelative(2f)
            close()
        }
    }.also { _notes = it }

private var _notes: ImageVector? = null
