package app.stationalarm.ui

import android.graphics.Rect
import android.view.LayoutInflater
import androidx.core.view.doOnNextLayout
import app.stationalarm.R
import app.stationalarm.databinding.ChipJourneyBinding
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

/** One button for each saved journey, and one to save another. The chosen one has a pencil to change it. */
class JourneyBar(
    private val group: ChipGroup,
    private val onChoose: (Journey) -> Unit,
    private val onChange: (Journey) -> Unit,
    private val onAdd: () -> Unit,
) {
    private val context = group.context
    private val chips = mutableMapOf<Journey, Chip>()
    private var isEmpty: Boolean? = null

    var chosen: Journey? = null
        set(value) {
            if (value == field) return
            field = value
            mark()
            // Otherwise the pencil could be outside of the screen.
            chips[value]?.let { chip ->
                chip.doOnNextLayout { it.requestRectangleOnScreen(Rect(0, 0, it.width, it.height)) }
            }
        }

    fun show(journeys: List<Journey>) {
        if (journeys == chips.keys.toList() && isEmpty == journeys.isEmpty()) return
        isEmpty = journeys.isEmpty()
        group.removeAllViews()
        chips.clear()
        journeys.forEach { chips[it] = addChip(it) }
        addButton(journeys.isEmpty())
        mark()
    }

    private fun addChip(journey: Journey): Chip = newChip().apply {
        text = journey.title
        closeIconContentDescription = context.getString(R.string.change_journey, journey.title)
        setOnClickListener {
            onChoose(journey)
            mark() // The chip switches itself off when it is pressed again.
        }
        setOnCloseIconClickListener { onChange(journey) }
        setOnLongClickListener {
            onChange(journey)
            true
        }
    }

    private fun addButton(isFirst: Boolean) = newChip().apply {
        id = R.id.add_journey
        setText(if (isFirst) R.string.add_first_journey else R.string.add_journey)
        contentDescription = context.getString(R.string.add_first_journey)
        isCheckable = false
        setChipIconResource(R.drawable.ic_add)
        setOnClickListener { onAdd() }
    }

    private fun newChip(): Chip {
        val chip = ChipJourneyBinding.inflate(LayoutInflater.from(context), group, false).root
        group.addView(chip)
        return chip
    }

    private fun mark() = chips.forEach { (journey, chip) ->
        chip.isChecked = journey == chosen
        chip.isCloseIconVisible = journey == chosen
    }
}
