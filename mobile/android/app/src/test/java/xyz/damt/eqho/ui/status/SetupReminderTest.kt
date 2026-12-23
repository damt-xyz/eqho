package xyz.damt.eqho.ui.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.ui.status.SetupStep.AUTO_INSERT
import xyz.damt.eqho.ui.status.SetupStep.FLOATING_BUTTON
import xyz.damt.eqho.ui.status.SetupStep.MICROPHONE
import xyz.damt.eqho.ui.status.SetupStep.MODEL

class SetupReminderTest {

    @Test
    fun `lists every step while eqho cannot work yet`() {
        val expected = SetupReminder(SetupStep.entries, done = 1, canClose = false)

        assertEquals(expected, setupReminder(setOf(MODEL), closed = false))
        assertEquals("closing never hides a required step", expected, setupReminder(setOf(MODEL), closed = true))
    }

    @Test
    fun `keeps reminding of the recommended steps that are left`() {
        assertEquals(
            SetupReminder(listOf(FLOATING_BUTTON, AUTO_INSERT), done = 2, canClose = true),
            setupReminder(setOf(MICROPHONE, MODEL), closed = false)
        )
        assertEquals(
            SetupReminder(listOf(AUTO_INSERT), done = 3, canClose = true),
            setupReminder(setOf(MICROPHONE, MODEL, FLOATING_BUTTON), closed = false)
        )
    }

    @Test
    fun `goes away when everything is done or the user closes it`() {
        assertNull(setupReminder(SetupStep.entries.toSet(), closed = false))
        assertNull(setupReminder(setOf(MICROPHONE, MODEL), closed = true))
    }

    @Test
    fun `comes back when android switches auto insert off`() {
        assertEquals(
            listOf(AUTO_INSERT),
            setupReminder(SetupStep.entries.toSet() - AUTO_INSERT, closed = false)?.steps
        )
    }
}
