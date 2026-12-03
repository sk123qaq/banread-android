package app.banread.app

import app.banread.model.WorkId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainActivityNavigationStateTest {

    private val bookId = WorkId("B0001")

    @Test
    fun `every route round trips through the save encoding`() {
        val routes = listOf(
            BanReadRoute.Bookshelf,
            BanReadRoute.Settings,
            BanReadRoute.BookDetail(bookId),
            BanReadRoute.ReflowReader(bookId),
            BanReadRoute.ReflowReader(WorkId("B0002"), forceReopen = true),
            BanReadRoute.PdfReader(WorkId("B0003")),
        )

        routes.forEach { route ->
            assertEquals(route, decodeBanReadRoute(route.encodeForSave()))
        }
    }

    @Test
    fun `unknown or truncated encodings decode to null`() {
        assertNull(decodeBanReadRoute(""))
        assertNull(decodeBanReadRoute("unknown"))
        assertNull(decodeBanReadRoute("detail|"))
        assertNull(decodeBanReadRoute("reflow|B0001"))
    }

    @Test
    fun `back stack saver restores the full stack for activity recreation`() {
        val restored = banReadBackStackSaver.restore(
            listOf("bookshelf", "detail|B0001", "reflow|B0001|1"),
        )

        assertNotNull(restored)
        assertEquals(
            listOf(
                BanReadRoute.Bookshelf,
                BanReadRoute.BookDetail(bookId),
                BanReadRoute.ReflowReader(bookId, forceReopen = true),
            ),
            restored!!.toList(),
        )
    }

    @Test
    fun `back stack saver falls back to the bookshelf when nothing survives`() {
        val restored = banReadBackStackSaver.restore(listOf("broken-entry"))

        assertEquals(listOf<BanReadRoute>(BanReadRoute.Bookshelf), restored!!.toList())
    }

    @Test
    fun `double tap navigation is deduped inside the window and allowed afterwards`() {
        val dedupe = NavigationDedupe()
        val route = BanReadRoute.BookDetail(bookId)

        assertTrue(dedupe.shouldNavigate(route, 1_000L))
        assertFalse(dedupe.shouldNavigate(route, 1_100L))
        assertFalse(dedupe.shouldNavigate(route, 1_749L))
        assertTrue(dedupe.shouldNavigate(route, 1_750L))
    }

    @Test
    fun `different routes are never deduped against each other`() {
        val dedupe = NavigationDedupe()

        assertTrue(dedupe.shouldNavigate(BanReadRoute.BookDetail(bookId), 1_000L))
        assertTrue(dedupe.shouldNavigate(BanReadRoute.ReflowReader(bookId), 1_050L))
        assertTrue(dedupe.shouldNavigate(BanReadRoute.BookDetail(bookId), 1_100L))
    }

    @Test
    fun `reopening the same book after backing out is allowed right away`() {
        val dedupe = NavigationDedupe()
        val route = BanReadRoute.BookDetail(bookId)

        assertTrue(dedupe.shouldNavigate(route, 1_000L))
        assertFalse(dedupe.shouldNavigate(route, 1_100L))

        dedupe.reset()

        assertTrue(dedupe.shouldNavigate(route, 1_150L))
    }
}
