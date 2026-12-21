/*
 * Copyright 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.feyrel.calendar.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector

internal val Icons.Filled.CalendarViewDay: ImageVector
    get() {
        if (_calendarViewDay != null) {
            return _calendarViewDay!!
        }
        _calendarViewDay = materialIcon(name = "Filled.CalendarViewDay") {
            materialPath {
                moveTo(3.0f, 17.0f)
                horizontalLineToRelative(18.0f)
                verticalLineToRelative(2.0f)
                lineTo(3.0f, 19.0f)
                close()
                moveTo(3.0f, 10.0f)
                horizontalLineToRelative(18.0f)
                verticalLineToRelative(5.0f)
                lineTo(3.0f, 15.0f)
                close()
                moveTo(3.0f, 6.0f)
                horizontalLineToRelative(18.0f)
                verticalLineToRelative(2.0f)
                lineTo(3.0f, 8.0f)
                close()
            }
        }
        return _calendarViewDay!!
    }

private var _calendarViewDay: ImageVector? = null
