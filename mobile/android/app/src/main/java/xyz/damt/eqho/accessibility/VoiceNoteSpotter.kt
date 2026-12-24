package xyz.damt.eqho.accessibility

import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.share.WHATSAPP_PACKAGE

/** A voice note in view: where its row and player are, and what tells Eqho which file it is. */
internal data class VoiceNoteOnScreen(
    val row: Rect,
    val player: Rect,
    val lengthSeconds: Int?,
    val minuteOfDay: Int?
)

/**
 * Finds the voice notes in an open WhatsApp chat. It asks Android for WhatsApp's voice note player
 * by its name, and inside that row for the length and the time. Messages are never asked for.
 */
internal object VoiceNoteSpotter {
    private const val PLAYER = "$WHATSAPP_PACKAGE:id/audio_seekbar"
    private const val PLAY_BUTTON = "$WHATSAPP_PACKAGE:id/control_btn"
    private const val ROW = "$WHATSAPP_PACKAGE:id/conversation_row_voice_note"
    private const val LENGTH = "$WHATSAPP_PACKAGE:id/description"
    private const val TIME = "$WHATSAPP_PACKAGE:id/date"
    private const val MAX_STEPS_TO_ROW = 8

    fun find(root: AccessibilityNodeInfo): List<VoiceNoteOnScreen> {
        val players = root.findAccessibilityNodeInfosByViewId(PLAYER).orEmpty()
        val found = players.filter { it.isVisibleToUser }.mapNotNull(::describe)
        if (BuildConfig.DEBUG) {
            // Counts and positions only, so a test phone can show why a button is missing.
            Log.d("EqhoVoiceNotes", "players=${players.size} voiceNotes=${found.size} " +
                found.joinToString { "${it.player.toShortString()} length=${it.lengthSeconds != null} time=${it.minuteOfDay != null}" })
        }
        return found
    }

    private fun describe(player: AccessibilityNodeInfo): VoiceNoteOnScreen? {
        val row = rowOf(player) ?: return null
        val bounds = boundsOf(player)
        row.findAccessibilityNodeInfosByViewId(PLAY_BUTTON)?.firstOrNull()?.let { bounds.union(boundsOf(it)) }
        return VoiceNoteOnScreen(
            row = boundsOf(row),
            player = bounds,
            lengthSeconds = firstText(row, LENGTH, ::parseLength),
            minuteOfDay = firstText(row, TIME, ::parseMinuteOfDay)
        )
    }

    /** Music and other audio files use the same player, but not this row. */
    private fun rowOf(player: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        generateSequence(player.parent) { it.parent }.take(MAX_STEPS_TO_ROW).firstOrNull { it.viewIdResourceName == ROW }

    private fun <T : Any> firstText(row: AccessibilityNodeInfo, id: String, parse: (String) -> T?): T? =
        row.findAccessibilityNodeInfosByViewId(id).orEmpty().firstNotNullOfOrNull { it.text?.toString()?.let(parse) }

    private fun boundsOf(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
}

private val CLOCK = Regex("""(\d{1,2})[:.](\d{2})(?:[:.](\d{2}))?""")

/** "0:32" is 32 seconds, "1:02:03" is an hour and a bit. Works with any script's digits. */
internal fun parseLength(text: String): Int? {
    val parts = CLOCK.find(plainDigits(text))?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.map { it.toInt() } ?: return null
    return parts.fold(0) { total, part -> total * 60 + part }
}

/** "14:05" and "2:05 PM" count from midnight. Which half of the day is left open, see [minutesApart]. */
internal fun parseMinuteOfDay(text: String): Int? {
    val (hours, minutes) = CLOCK.find(plainDigits(text))?.destructured ?: return null
    return (hours.toInt() * 60 + minutes.toInt()).takeIf { hours.toInt() < 24 && minutes.toInt() < 60 }
}

private fun plainDigits(text: String): String =
    text.map { if (it.isDigit()) Character.getNumericValue(it).digitToChar() else it }.joinToString("")

private const val HALF_A_DAY = 12 * 60

/** The file may arrive a little after the message was sent. */
internal const val MINUTES_APART = 2

/** The 12-hour clock's AM and PM are written differently in every language, so half a day apart is a match. */
internal fun minutesApart(minuteOfDay: Int, other: Int): Int {
    val apart = Math.floorMod(minuteOfDay - other, HALF_A_DAY)
    return minOf(apart, HALF_A_DAY - apart)
}

/**
 * The middle of the button. A sent voice note leaves room on its left, a received one on its right,
 * and the button takes the free strip along that edge.
 */
internal fun voiceNoteButtonCenterX(rowLeft: Int, rowRight: Int, playerLeft: Int, playerRight: Int, insetPx: Int): Int =
    if (playerLeft - rowLeft > rowRight - playerRight) rowLeft + insetPx else rowRight - insetPx
