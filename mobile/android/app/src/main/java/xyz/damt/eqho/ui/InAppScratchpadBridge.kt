package xyz.damt.eqho.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import xyz.damt.eqho.accessibility.spliceTextAtSelection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Direct in-process dictation target for Eqho's own Compose scratchpads (Onboarding Screen 5 and
 * the Dictate tab). Lets [xyz.damt.eqho.overlay.EqhoOverlayService] insert live clauses and final
 * transcripts straight into the active [TextFieldValue] without routing through Accessibility or
 * writing to the system clipboard.
 */
internal interface InAppScratchpadTarget {
    fun charBeforeCursor(): String
    fun insertText(text: String, forceLeadingSpace: Boolean = false): Boolean
    fun deleteLastChars(count: Int): Boolean
}

/**
 * Thread-safe registry holding the single currently focused in-app scratchpad target, if any.
 * Each scratchpad registers under a unique [token] while focused and lifecycle-started, and
 * unregisters with that exact token on blur, `ON_STOP`, Clear, or composition disposal.
 */
internal object InAppScratchpadBridge {
    private val lock = Any()
    private var activeToken: Any? = null
    private var activeTarget: InAppScratchpadTarget? = null

    fun register(token: Any, target: InAppScratchpadTarget) {
        synchronized(lock) {
            activeToken = token
            activeTarget = target
        }
    }

    fun unregister(token: Any) {
        synchronized(lock) {
            if (activeToken === token) {
                activeToken = null
                activeTarget = null
            }
        }
    }

    fun isActive(): Boolean = synchronized(lock) { activeTarget != null }

    fun isTokenActive(token: Any): Boolean = synchronized(lock) { activeToken === token }

    fun charBeforeCursor(): String {
        val target = synchronized(lock) { activeTarget } ?: return ""
        return target.charBeforeCursor()
    }

    fun insertText(text: String, forceLeadingSpace: Boolean = false): Boolean {
        val target = synchronized(lock) { activeTarget } ?: return false
        return target.insertText(text, forceLeadingSpace)
    }

    fun deleteLastChars(count: Int): Boolean {
        val target = synchronized(lock) { activeTarget } ?: return false
        return target.deleteLastChars(count)
    }

    fun clearAllForTest() {
        synchronized(lock) {
            activeToken = null
            activeTarget = null
        }
    }
}

/**
 * Returns the single character immediately preceding the cursor/selection start, or `""` when the
 * field is empty or the cursor sits at index `0`.
 */
internal fun charBeforeCursorForValue(current: TextFieldValue): String {
    val text = current.text
    if (text.isEmpty()) return ""
    val cursor = minOf(current.selection.start, current.selection.end).coerceIn(0, text.length)
    if (cursor <= 0) return ""
    return text[cursor - 1].toString()
}

/**
 * Pure-Kotlin helper that splices dictated text into a Compose [TextFieldValue] at the current
 * selection using [spliceTextAtSelection], advancing the cursor to the end of the inserted text
 * and clearing any stale IME composing span.
 */
internal fun spliceScratchpadValue(
    current: TextFieldValue,
    insertText: String,
    forceLeadingSpace: Boolean = false
): TextFieldValue {
    if (insertText.isBlank()) return current
    val spliced = spliceTextAtSelection(
        existingText = current.text,
        isShowingHint = false,
        selectionStart = current.selection.start,
        selectionEnd = current.selection.end,
        insertText = insertText,
        forceLeadingSpace = forceLeadingSpace
    )
    return current.copy(
        text = spliced.text,
        selection = TextRange(spliced.cursorIndex),
        composition = null
    )
}

/**
 * Pure-Kotlin helper that deletes up to [count] characters immediately before the cursor/selection
 * start in a Compose [TextFieldValue].
 */
internal fun deleteLastCharsFromValue(
    current: TextFieldValue,
    count: Int
): TextFieldValue {
    if (count <= 0 || current.text.isEmpty()) return current
    val text = current.text
    val start = minOf(current.selection.start, current.selection.end).coerceIn(0, text.length)
    val end = maxOf(current.selection.start, current.selection.end).coerceIn(0, text.length)
    val deleteStart = (start - count).coerceAtLeast(0)
    if (deleteStart == end) return current
    val updated = text.substring(0, deleteStart) + text.substring(end)
    return current.copy(
        text = updated,
        selection = TextRange(deleteStart),
        composition = null
    )
}

private const val MAIN_THREAD_DISPATCH_TIMEOUT_MS = 500L

private class MainThreadScratchpadTarget(
    private val token: Any,
    private val valueState: MutableState<TextFieldValue>
) : InAppScratchpadTarget {

    private fun <T> runOnMainThreadSync(block: () -> T): T? {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            return block()
        }
        val result = AtomicReference<T?>()
        val latch = CountDownLatch(1)
        val posted = Handler(mainLooper).post {
            try {
                result.set(block())
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return null
        val completed = try {
            latch.await(MAIN_THREAD_DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        return if (completed) result.get() else null
    }

    override fun charBeforeCursor(): String {
        return runOnMainThreadSync {
            if (!InAppScratchpadBridge.isTokenActive(token)) return@runOnMainThreadSync ""
            charBeforeCursorForValue(valueState.value)
        }.orEmpty()
    }

    override fun insertText(text: String, forceLeadingSpace: Boolean): Boolean {
        if (text.isBlank()) return false
        return runOnMainThreadSync {
            if (!InAppScratchpadBridge.isTokenActive(token)) return@runOnMainThreadSync false
            valueState.value = spliceScratchpadValue(
                current = valueState.value,
                insertText = text,
                forceLeadingSpace = forceLeadingSpace
            )
            true
        } == true
    }

    override fun deleteLastChars(count: Int): Boolean {
        if (count <= 0) return false
        return runOnMainThreadSync {
            if (!InAppScratchpadBridge.isTokenActive(token)) return@runOnMainThreadSync false
            val current = valueState.value
            val updated = deleteLastCharsFromValue(current, count)
            if (updated.text == current.text) return@runOnMainThreadSync false
            valueState.value = updated
            true
        } == true
    }
}

/**
 * Registers [valueState] on [InAppScratchpadBridge] strictly while [enabled], [isFocused], and the
 * host lifecycle is at least [Lifecycle.State.STARTED]. Immediately clears registration on
 * `ON_STOP`, blur, disabling, or composition disposal so switching to another app never leaves the
 * scratchpad intercepting dictation.
 */
@Composable
internal fun BindInAppScratchpad(
    token: Any,
    valueState: MutableState<TextFieldValue>,
    isFocused: Boolean,
    enabled: Boolean = true
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner, token) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> lifecycleStarted = true
                Lifecycle.Event.ON_STOP -> {
                    lifecycleStarted = false
                    InAppScratchpadBridge.unregister(token)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        lifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val target = remember(token, valueState) {
        MainThreadScratchpadTarget(token = token, valueState = valueState)
    }
    val shouldRegister = enabled && isFocused && lifecycleStarted

    DisposableEffect(token, target, shouldRegister) {
        if (shouldRegister) {
            InAppScratchpadBridge.register(token, target)
        } else {
            InAppScratchpadBridge.unregister(token)
        }
        onDispose {
            InAppScratchpadBridge.unregister(token)
        }
    }
}
