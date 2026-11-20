package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.window.DialogProperties

/**
 * The app's dialogs, menu and date picker. Material draws its own default box (a lilac grey, #ECE6F0) when no colours
 * are given, and the app sets no Material colour scheme. Each one here draws on the paper with navy ink instead, and
 * DialogContrastTest fails on a direct Material dialog, menu or picker call anywhere else in ui/.
 */
@Composable
fun ThemedDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    containerColor: Color = Tokens.paper,
    shape: Shape = RoundedCornerShape(Tokens.corner),
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        title = title,
        text = text,
        containerColor = containerColor,
        shape = shape,
        titleContentColor = Tokens.ink,
        textContentColor = Tokens.ink,
        iconContentColor = Tokens.ink,
        properties = properties,
    )
}

@Composable
fun ThemedMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier, containerColor = Tokens.sheet, content = content)
}

/** Paper and navy for the date picker: days, weekdays, the year list and the selected day (navy, paper words). */
@Composable
fun themedDateColors(): DatePickerColors = DatePickerDefaults.colors(
    containerColor = Tokens.paper,
    titleContentColor = Tokens.ink,
    headlineContentColor = Tokens.ink,
    weekdayContentColor = Tokens.ink,
    subheadContentColor = Tokens.ink,
    navigationContentColor = Tokens.ink,
    yearContentColor = Tokens.ink,
    disabledYearContentColor = Tokens.placeholder,
    currentYearContentColor = Tokens.ink,
    selectedYearContentColor = Tokens.paper,
    selectedYearContainerColor = Tokens.ink,
    dayContentColor = Tokens.ink,
    disabledDayContentColor = Tokens.placeholder,
    selectedDayContentColor = Tokens.paper,
    selectedDayContainerColor = Tokens.ink,
    todayContentColor = Tokens.ink,
    todayDateBorderColor = Tokens.ink,
    dividerColor = Tokens.rule,
)

@Composable
fun ThemedDateDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    DatePickerDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton, dismissButton = dismissButton, colors = themedDateColors(), content = content)
}

@Composable
fun ThemedDatePicker(state: DatePickerState, modifier: Modifier = Modifier) {
    DatePicker(state = state, modifier = modifier, colors = themedDateColors())
}
