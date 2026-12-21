package org.feyrel.calendar.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Add
import org.feyrel.calendar.ui.icons.CalendarMonth
import org.feyrel.calendar.ui.icons.Close
import org.feyrel.calendar.ui.icons.EditCalendar
import org.feyrel.calendar.ui.icons.Event
import org.feyrel.calendar.ui.icons.FlashOn
import org.feyrel.calendar.ui.icons.MoreVert
import org.feyrel.calendar.ui.icons.Search
import org.feyrel.calendar.ui.icons.Settings
import org.feyrel.calendar.ui.icons.Sync
import org.feyrel.calendar.ui.icons.CalendarViewDay
import org.feyrel.calendar.ui.icons.DateRange
import org.feyrel.calendar.ui.icons.ViewWeek
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.feyrel.calendar.R
import org.feyrel.calendar.ui.CalendarViewMode
import org.feyrel.calendar.ui.theme.CalendarTokens

enum class FabMenuState {
    COLLAPSED,
    PRIMARY_CREATE,
    SECONDARY_TOOLS,
}

@Composable
fun CompactBottomBar(
    currentMode: CalendarViewMode,
    onSelectMode: (CalendarViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = CalendarTokens.HairlineWidth,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CalendarViewMode.entries.forEach { mode ->
                    val icon = when (mode) {
                        CalendarViewMode.YEAR -> Icons.Default.DateRange
                        CalendarViewMode.MONTH -> Icons.Default.CalendarMonth
                        CalendarViewMode.WEEK -> Icons.Default.ViewWeek
                        CalendarViewMode.DAY -> Icons.Default.CalendarViewDay
                    }
                    val reselectLabel = if (mode == CalendarViewMode.YEAR) {
                        stringResource(R.string.nav_jump_current_year)
                    } else {
                        stringResource(R.string.nav_jump_today)
                    }
                    val label = stringResource(mode.labelRes)
                    BottomViewTab(
                        icon = icon,
                        label = label,
                        contentDescriptionText = stringResource(R.string.view_mode_content_description, label),
                        isSelected = currentMode == mode,
                        onClick = { onSelectMode(mode) },
                        onClickLabel = reselectLabel.takeIf { mode == currentMode },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomViewTab(
    icon: ImageVector,
    label: String,
    contentDescriptionText: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    onClickLabel: String?,
    modifier: Modifier = Modifier,
) {
    val fg = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 50.dp) // >= 48dp touch target, expands cleanly at large font scales
            .padding(vertical = 2.dp)
            .clickable(onClick = onClick, onClickLabel = onClickLabel)
            .semantics {
                role = Role.Tab
                selected = isSelected
                contentDescription = contentDescriptionText
            },
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1,
        )
        Spacer(Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(18.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DualCollapsibleFabOverlay(
    menuState: FabMenuState,
    conflictCount: Int,
    onChangeMenuState: (FabMenuState) -> Unit,
    onOpenQuickAdd: () -> Unit,
    onOpenTraditionalForm: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenCalendars: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = menuState != FabMenuState.COLLAPSED) {
        onChangeMenuState(FabMenuState.COLLAPSED)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Dismiss scrim when either FAB menu is expanded
        if (menuState != FabMenuState.COLLAPSED) {
            val dismissMenuCd = stringResource(R.string.action_close)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onChangeMenuState(FabMenuState.COLLAPSED) },
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = dismissMenuCd
                    }
            )
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 14.dp),
        ) {
            FabMenuVisibility(visible = menuState == FabMenuState.PRIMARY_CREATE) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FabActionPill(
                        label = stringResource(R.string.fab_quick_add),
                        icon = Icons.Default.FlashOn,
                        onClick = {
                            onChangeMenuState(FabMenuState.COLLAPSED)
                            onOpenQuickAdd()
                        },
                    )
                    FabActionPill(
                        label = stringResource(R.string.fab_new_event),
                        icon = Icons.Default.EditCalendar,
                        onClick = {
                            onChangeMenuState(FabMenuState.COLLAPSED)
                            onOpenTraditionalForm()
                        },
                    )
                }
            }

            FabMenuVisibility(visible = menuState == FabMenuState.SECONDARY_TOOLS) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FabActionPill(
                        label = stringResource(R.string.fab_search),
                        icon = Icons.Default.Search,
                        onClick = {
                            onChangeMenuState(FabMenuState.COLLAPSED)
                            onOpenSearch()
                        },
                    )
                    FabActionPill(
                        label = stringResource(R.string.fab_calendars),
                        icon = Icons.Default.Event,
                        onClick = {
                            onChangeMenuState(FabMenuState.COLLAPSED)
                            onOpenCalendars()
                        },
                    )
                    FabActionPill(
                        label = if (conflictCount > 0) stringResource(R.string.fab_sync_with_conflicts, conflictCount) else stringResource(R.string.fab_sync),
                        icon = Icons.Default.Sync,
                        onClick = {
                            onChangeMenuState(FabMenuState.COLLAPSED)
                            onOpenSync()
                        },
                    )
                    FabActionPill(
                        label = stringResource(R.string.fab_settings),
                        icon = Icons.Default.Settings,
                        onClick = {
                            onChangeMenuState(FabMenuState.COLLAPSED)
                            onOpenSettings()
                        },
                    )
                }
            }

            val moreToolsCd = stringResource(R.string.fab_more_tools_cd)
            val primaryFabCd = stringResource(R.string.fab_primary_cd)
            val creationOptionsCd = stringResource(R.string.fab_creation_options)

            // Compact bottom-right paired FABs: lighter visual weight while preserving >=48dp touch targets
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BadgedBox(
                    badge = {
                        if (conflictCount > 0) {
                            Badge { Text(conflictCount.toString()) }
                        }
                    }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(CalendarTokens.MinTouchTarget)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                onChangeMenuState(
                                    if (menuState == FabMenuState.SECONDARY_TOOLS) FabMenuState.COLLAPSED
                                    else FabMenuState.SECONDARY_TOOLS
                                )
                            }
                            .semantics {
                                role = Role.Button
                                contentDescription = moreToolsCd
                            },
                    ) {
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowElevation = 1.dp,
                            modifier = Modifier
                                .size(44.dp)
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outline,
                                    shape = RoundedCornerShape(13.dp),
                                ),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = if (menuState == FabMenuState.SECONDARY_TOOLS) Icons.Default.Close else Icons.Default.MoreVert,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                // Primary + FAB: normal tap immediately opens Quick Add; long-press (or custom a11y action) opens creation menu
                Surface(
                    shape = RoundedCornerShape(15.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .combinedClickable(
                            onClick = {
                                if (menuState != FabMenuState.COLLAPSED) {
                                    onChangeMenuState(FabMenuState.COLLAPSED)
                                } else {
                                    onOpenQuickAdd()
                                }
                            },
                            onLongClick = {
                                onChangeMenuState(
                                    if (menuState == FabMenuState.PRIMARY_CREATE) FabMenuState.COLLAPSED
                                    else FabMenuState.PRIMARY_CREATE
                                )
                            },
                        )
                        .semantics {
                            role = Role.Button
                            contentDescription = primaryFabCd
                            customActions = listOf(
                                CustomAccessibilityAction(creationOptionsCd) {
                                    onChangeMenuState(
                                        if (menuState == FabMenuState.PRIMARY_CREATE) FabMenuState.COLLAPSED
                                        else FabMenuState.PRIMARY_CREATE
                                    )
                                    true
                                }
                            )
                        },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(
                            imageVector = if (menuState == FabMenuState.PRIMARY_CREATE) Icons.Default.Close else Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FabMenuVisibility(visible: Boolean, content: @Composable () -> Unit) {
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    if (scale?.scaleFactor == 0f) {
        if (visible) content()
    } else {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(150)) +
                expandVertically(tween(180), expandFrom = Alignment.Bottom, clip = false) +
                slideInVertically(tween(180)) { it / 20 },
            exit = fadeOut(tween(105)) +
                shrinkVertically(tween(130), shrinkTowards = Alignment.Bottom, clip = false) +
                slideOutVertically(tween(130)) { it / 20 },
        ) { content() }
    }
}

@Composable
private fun FabActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .defaultMinSize(minHeight = CalendarTokens.MinTouchTarget)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
