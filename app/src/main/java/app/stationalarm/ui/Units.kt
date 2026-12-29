package app.stationalarm.ui

import androidx.core.view.children
import app.stationalarm.trip.DistanceUnit
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup

/** The chosen unit of a group with a button for each [DistanceUnit], in the same order. */
var MaterialButtonToggleGroup.unit: DistanceUnit
    get() = DistanceUnit.entries[buttons.indexOfFirst { it.id == checkedButtonId }.coerceAtLeast(0)]
    set(value) = check(buttons[value.ordinal].id)

private val MaterialButtonToggleGroup.buttons: List<MaterialButton>
    get() = children.filterIsInstance<MaterialButton>().toList()
