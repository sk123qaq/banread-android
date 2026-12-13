package app.banread.app.ui

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ReaderTheme
import org.robolectric.Shadows

@Composable
internal fun BanReadTestHost(
    theme: ReaderTheme = ReaderTheme.SEPIA_WARM,
    content: @Composable () -> Unit,
) {
    BanReadTheme(readerTheme = theme, content = content)
}

internal fun ComposeContentTestRule.waitForText(
    text: String,
    substring: Boolean = false,
    timeoutMillis: Long = 5_000L,
) {
    try {
        waitUntil(timeoutMillis = timeoutMillis) {
            onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    } catch (t: Throwable) {
        val tree = runCatching { onRoot().printToString() }.getOrElse { it.toString() }
        throw AssertionError("Timed out waiting for text='$text' (substring=$substring). Tree:\n$tree", t)
    }
}

internal fun ComposeContentTestRule.waitForTextGone(
    text: String,
    substring: Boolean = false,
    timeoutMillis: Long = 5_000L,
) {
    waitUntil(timeoutMillis = timeoutMillis) {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty()
    }
}

internal fun ComposeContentTestRule.waitForTag(
    tag: String,
    timeoutMillis: Long = 5_000L,
) {
    waitUntil(timeoutMillis = timeoutMillis) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}

internal fun ComposeContentTestRule.waitForContentDescription(
    desc: String,
    timeoutMillis: Long = 5_000L,
) {
    waitUntil(timeoutMillis = timeoutMillis) {
        onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
    }
}

/**
 * Workaround for Compose 1.7 + Robolectric where an `AlertDialog` hosting a `TextField`
 * keeps `AndroidComposeView.hasPendingMeasureOrLayout = true` while `DialogLayout.usePlatformDefaultWidth`
 * is `true`, stalling `waitForIdle()` until Espresso times out.
 */
internal fun ComposeContentTestRule.stabilizeTextDialogAndAwaitTitle(
    dialogTitle: String,
    openAction: () -> Unit,
) {
    mainClock.autoAdvance = false
    try {
        openAction()
        repeat(5) {
            mainClock.advanceTimeByFrame()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            disablePlatformDefaultWidthOnDialogRoots()
        }
    } finally {
        mainClock.autoAdvance = true
    }
    waitForText(dialogTitle)
}

private fun ComposeContentTestRule.disablePlatformDefaultWidthOnDialogRoots() {
    val roots = mutableSetOf<ViewRootForTest>()
    fun walk(obj: Any, depth: Int) {
        if (depth > 3) return
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java) {
            for (field in cls.declaredFields) {
                field.isAccessible = true
                val value = runCatching { field.get(obj) }.getOrNull() ?: continue
                val name = value.javaClass.name
                if (name.contains("ComposeRootRegistry")) {
                    val registered = runCatching {
                        value.javaClass.getMethod("getRegisteredComposeRoots").invoke(value) as? Set<*>
                    }.getOrNull()
                    registered?.mapNotNull { it as? ViewRootForTest }?.let { roots.addAll(it) }
                } else if (name.contains("compose.ui.test")) {
                    walk(value, depth + 1)
                }
            }
            cls = cls.superclass
        }
    }
    walk(this, 0)
    roots.forEach { root ->
        val parent = root.view.parent ?: return@forEach
        if (parent.javaClass.name == "androidx.compose.ui.window.DialogLayout") {
            runCatching {
                val setter = parent.javaClass.getDeclaredMethod(
                    "setUsePlatformDefaultWidth",
                    Boolean::class.javaPrimitiveType,
                )
                setter.isAccessible = true
                setter.invoke(parent, false)
                parent.requestLayout()
            }
        }
    }
}
