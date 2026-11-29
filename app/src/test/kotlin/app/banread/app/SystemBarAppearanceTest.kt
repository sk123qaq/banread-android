package app.banread.app

import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import app.banread.app.ui.theme.applySystemBarAppearance
import app.banread.model.ReaderTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemBarAppearanceTest {

    @Test
    fun `applySystemBarAppearance syncs light and dark status and navigation bar icons for all 5 themes`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val window = activity.window
        val decorView = window.decorView
        val controller = WindowCompat.getInsetsController(window, decorView)

        for (lightTheme in listOf(
            ReaderTheme.SEPIA_WARM,
            ReaderTheme.PAPER_LIGHT,
            ReaderTheme.EINK_HIGH_CONTRAST,
        )) {
            applySystemBarAppearance(window, decorView, lightTheme)
            assertTrue("Expected light status bars for $lightTheme", controller.isAppearanceLightStatusBars)
            assertTrue("Expected light nav bars for $lightTheme", controller.isAppearanceLightNavigationBars)
        }

        for (darkTheme in listOf(
            ReaderTheme.SLATE_NIGHT,
            ReaderTheme.AMOLED_BLACK,
        )) {
            applySystemBarAppearance(window, decorView, darkTheme)
            assertFalse("Expected dark status bars (light icons) for $darkTheme", controller.isAppearanceLightStatusBars)
            assertFalse("Expected dark nav bars (light icons) for $darkTheme", controller.isAppearanceLightNavigationBars)
        }
    }
}
