package xyz.damt.eqho.ui.status

/** The steps of the setup card, in the order they are shown. */
enum class SetupStep(val required: Boolean) {
    MICROPHONE(required = true),
    MODEL(required = true),
    FLOATING_BUTTON(required = false),
    AUTO_INSERT(required = false)
}

/**
 * @property steps the rows to show
 * @property done finished steps out of all of them
 * @property canClose true once Eqho works and only recommended steps are left
 */
data class SetupReminder(val steps: List<SetupStep>, val done: Int, val canClose: Boolean)

/**
 * What the setup card on top of the Dictate tab shows, or null for no card.
 *
 * While Eqho cannot work yet, every step is listed. After that only the open recommended ones
 * stay, until they are done or the user closes the card.
 */
fun setupReminder(finished: Set<SetupStep>, closed: Boolean): SetupReminder? {
    val left = SetupStep.entries - finished
    val works = left.none { it.required }
    if (left.isEmpty() || (works && closed)) return null
    return SetupReminder(
        steps = if (works) left else SetupStep.entries,
        done = finished.size,
        canClose = works
    )
}
