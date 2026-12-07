package app.banread.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeFactory
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.settings.FeedbackTone
import app.banread.app.ui.settings.SYSTEM_FONT_OPTIONS
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.reader.ReaderEngineFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W31FontSeamTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `system font options strictly list 3 choices without fake wenkai, and FontManager seam handles import, dedup, invalidation, and delete fallback`() = runTest {
        assertEquals(listOf("", "Noto Serif CJK SC", "Noto Sans CJK SC"), SYSTEM_FONT_OPTIONS.map { it.fontFamily })
        assertEquals(listOf("系统默认", "系统宋体", "系统黑体"), SYSTEM_FONT_OPTIONS.map { it.title })
        assertTrue(SYSTEM_FONT_OPTIONS.none { it.title.contains("霞鹜") })

        val context: Context = ApplicationProvider.getApplicationContext()
        val filesRoot = tempFolder.newFolder("w31_font_seam")
        val fontManager = ReaderEngineFactory.createFontManager(
            context = context,
            filesRoot = filesRoot,
            allowInMemory = true,
        )
        val prefs = InMemoryAppPreferencesStore()
        val reader = FakeReaderEngine()
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = fontManager,
            appPreferences = prefs,
            readerEngine = reader,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        try {
            vm.selectDefaultFont("Noto Sans CJK SC", "系统黑体")
            advanceUntilIdle()
            assertEquals("Noto Sans CJK SC", prefs.state.value.typography.fontFamily)
            assertEquals(1, reader.invalidateFontCacheCalls)

            val rawTtf = buildSyntheticTtf("KaiTiUiTest")
            val validFile = tempFolder.newFile("ui_valid.ttf").apply { writeBytes(rawTtf) }
            val dupBytesFile = tempFolder.newFile("ui_dup_bytes.ttf").apply { writeBytes(rawTtf) }
            val dupFamilyFile = tempFolder.newFile("ui_dup_family.ttf").apply { writeBytes(rawTtf + byteArrayOf(1, 2, 3, 4)) }
            val brokenFile = tempFolder.newFile("ui_broken.ttf").apply { writeBytes("NOT_A_VALID_FONT_FILE".toByteArray()) }

            vm.importCustomFont(validFile.absolutePath)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.customFonts.size)
            assertEquals(FeedbackTone.SUCCESS, vm.uiState.value.fontFeedback?.tone)
            assertEquals(2, reader.invalidateFontCacheCalls)

            val importedFont = vm.uiState.value.customFonts.single()
            assertEquals("KaiTiUiTest", importedFont.displayName)
            assertFalse(importedFont.filePath.isBlank())

            vm.importCustomFont(dupBytesFile.absolutePath)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.customFonts.size)
            assertEquals(FeedbackTone.WARNING, vm.uiState.value.fontFeedback?.tone)
            assertTrue(vm.uiState.value.fontFeedback?.message?.contains("已跳过重复字体") == true)

            vm.importCustomFont(dupFamilyFile.absolutePath)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.customFonts.size)
            assertEquals(FeedbackTone.WARNING, vm.uiState.value.fontFeedback?.tone)

            vm.importCustomFont(brokenFile.absolutePath)
            advanceUntilIdle()
            assertEquals(FeedbackTone.ERROR, vm.uiState.value.fontFeedback?.tone)
            assertNotNull(vm.uiState.value.fontFeedback?.message)
            assertEquals(1, vm.uiState.value.customFonts.size)

            vm.selectDefaultFont(importedFont.displayName, importedFont.displayName)
            advanceUntilIdle()
            assertEquals("KaiTiUiTest", prefs.state.value.typography.fontFamily)
            val cacheBeforeDelete = reader.invalidateFontCacheCalls

            vm.deleteCustomFont(importedFont.fontId)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.customFonts.isEmpty())
            assertEquals("", prefs.state.value.typography.fontFamily)
            assertEquals(cacheBeforeDelete + 1, reader.invalidateFontCacheCalls)
            assertTrue(vm.uiState.value.fontFeedback?.message?.contains("系统默认") == true)
        } finally {
            fontManager.close()
        }
    }

    private fun buildSyntheticTtf(familyName: String): ByteArray {
        val nameBytes = familyName.toByteArray(Charsets.UTF_16BE)
        val stringOffset = 6 + 12
        val nameTable = ByteBuffer.allocate(stringOffset + nameBytes.size).order(ByteOrder.BIG_ENDIAN)
        nameTable.putShort(0)
        nameTable.putShort(1)
        nameTable.putShort(stringOffset.toShort())
        nameTable.putShort(3)
        nameTable.putShort(1)
        nameTable.putShort(0x0409)
        nameTable.putShort(1)
        nameTable.putShort(nameBytes.size.toShort())
        nameTable.putShort(0)
        nameTable.put(nameBytes)

        val nameBytesFull = nameTable.array()
        val headerSize = 12 + 16
        val total = ByteBuffer.allocate(headerSize + nameBytesFull.size).order(ByteOrder.BIG_ENDIAN)
        total.putInt(0x00010000)
        total.putShort(1)
        total.putShort(16)
        total.putShort(0)
        total.putShort(0)
        total.put("name".toByteArray(Charsets.US_ASCII))
        total.putInt(0)
        total.putInt(headerSize)
        total.putInt(nameBytesFull.size)
        total.put(nameBytesFull)
        return total.array()
    }
}
