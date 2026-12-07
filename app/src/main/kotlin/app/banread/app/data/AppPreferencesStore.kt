package app.banread.app.data

import android.content.Context
import android.content.SharedPreferences
import app.banread.model.DeviceId
import app.banread.model.ReaderTheme
import app.banread.model.TextAlignment
import app.banread.model.TypographyProfile
import app.banread.reader.PaginationMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class AppPreferencesState(
    val theme: ReaderTheme = ReaderTheme.SEPIA_WARM,
    val volumeKeyPageTurn: Boolean = true,
    val paginationMode: PaginationMode = PaginationMode.SLIDE,
    val typography: TypographyProfile = TypographyProfile(
        fontFamily = "Noto Serif CJK SC",
        fontSizeSp = 17f,
        lineHeightMultiplier = 1.84f,
        paragraphSpacingDp = 12f,
        horizontalMarginDp = 20f,
        squeezeChinesePunctuation = true,
    ),
    val deviceId: DeviceId = DeviceId("local-android"),
    val deviceName: String = "",
    val keepScreenOn: Boolean = false,
    val followSystemDark: Boolean = false,
)

interface AppPreferencesPort {
    val state: StateFlow<AppPreferencesState>
    fun setTheme(theme: ReaderTheme)
    fun setVolumeKeyPageTurn(enabled: Boolean)
    fun setPaginationMode(mode: PaginationMode)
    fun updateTypography(profile: TypographyProfile)
    fun setDeviceName(name: String) {}
    fun setKeepScreenOn(enabled: Boolean) {}
    fun setFollowSystemDark(enabled: Boolean) {}
}

fun resolveEffectiveReaderTheme(
    selectedTheme: ReaderTheme,
    followSystemDark: Boolean,
    systemIsDark: Boolean,
): ReaderTheme {
    if (!followSystemDark) return selectedTheme
    val alreadyDark = selectedTheme == ReaderTheme.SLATE_NIGHT || selectedTheme == ReaderTheme.AMOLED_BLACK
    return when {
        systemIsDark && alreadyDark -> selectedTheme
        systemIsDark -> ReaderTheme.SLATE_NIGHT
        alreadyDark -> ReaderTheme.SEPIA_WARM
        else -> selectedTheme
    }
}

class InMemoryAppPreferencesStore(
    initial: AppPreferencesState = AppPreferencesState(),
) : AppPreferencesPort {
    private val _state = MutableStateFlow(initial)
    override val state: StateFlow<AppPreferencesState> = _state.asStateFlow()

    override fun setTheme(theme: ReaderTheme) {
        _state.value = _state.value.copy(theme = theme)
    }

    override fun setVolumeKeyPageTurn(enabled: Boolean) {
        _state.value = _state.value.copy(volumeKeyPageTurn = enabled)
    }

    override fun setPaginationMode(mode: PaginationMode) {
        _state.value = _state.value.copy(paginationMode = mode)
    }

    override fun updateTypography(profile: TypographyProfile) {
        _state.value = _state.value.copy(typography = profile)
    }

    override fun setDeviceName(name: String) {
        _state.value = _state.value.copy(deviceName = name.trim())
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        _state.value = _state.value.copy(keepScreenOn = enabled)
    }

    override fun setFollowSystemDark(enabled: Boolean) {
        _state.value = _state.value.copy(followSystemDark = enabled)
    }
}

class SharedPrefsAppPreferencesStore(
    context: Context,
) : AppPreferencesPort {

    private val prefs: SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadInitial())
    override val state: StateFlow<AppPreferencesState> = _state.asStateFlow()

    override fun setTheme(theme: ReaderTheme) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _state.value = _state.value.copy(theme = theme)
    }

    override fun setVolumeKeyPageTurn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOLUME_TURN, enabled).apply()
        _state.value = _state.value.copy(volumeKeyPageTurn = enabled)
    }

    override fun setPaginationMode(mode: PaginationMode) {
        prefs.edit().putString(KEY_PAGINATION, mode.name).apply()
        _state.value = _state.value.copy(paginationMode = mode)
    }

    override fun updateTypography(profile: TypographyProfile) {
        prefs.edit()
            .putString(KEY_FONT_FAMILY, profile.fontFamily)
            .putFloat(KEY_FONT_SIZE, profile.fontSizeSp)
            .putFloat(KEY_LINE_HEIGHT, profile.lineHeightMultiplier)
            .putFloat(KEY_PARA_SPACING, profile.paragraphSpacingDp)
            .putFloat(KEY_MARGIN_DP, profile.horizontalMarginDp)
            .putBoolean(KEY_SQUEEZE_PUNCT, profile.squeezeChinesePunctuation)
            .putString(KEY_TEXT_ALIGNMENT, profile.textAlignment.name)
            .apply()
        _state.value = _state.value.copy(typography = profile)
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, enabled).apply()
        _state.value = _state.value.copy(keepScreenOn = enabled)
    }

    override fun setDeviceName(name: String) {
        val clean = name.trim()
        prefs.edit().putString(KEY_DEVICE_NAME, clean).apply()
        _state.value = _state.value.copy(deviceName = clean)
    }

    override fun setFollowSystemDark(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FOLLOW_SYSTEM_DARK, enabled).apply()
        _state.value = _state.value.copy(followSystemDark = enabled)
    }

    private fun loadInitial(): AppPreferencesState {
        val defaults = AppPreferencesState()
        val theme = prefs.getString(KEY_THEME, null)
            ?.let { runCatching { ReaderTheme.valueOf(it) }.getOrNull() }
            ?: defaults.theme
        val pagination = prefs.getString(KEY_PAGINATION, null)
            ?.let { runCatching { PaginationMode.valueOf(it) }.getOrNull() }
            ?: defaults.paginationMode
        val typography = TypographyProfile(
            fontFamily = prefs.getString(KEY_FONT_FAMILY, defaults.typography.fontFamily)
                ?: defaults.typography.fontFamily,
            fontSizeSp = prefs.getFloat(KEY_FONT_SIZE, defaults.typography.fontSizeSp).coerceIn(12f, 36f),
            lineHeightMultiplier = prefs.getFloat(KEY_LINE_HEIGHT, defaults.typography.lineHeightMultiplier)
                .coerceIn(1.2f, 2.4f),
            paragraphSpacingDp = prefs.getFloat(KEY_PARA_SPACING, defaults.typography.paragraphSpacingDp)
                .coerceIn(0f, 28f),
            horizontalMarginDp = prefs.getFloat(KEY_MARGIN_DP, defaults.typography.horizontalMarginDp)
                .coerceIn(8f, 40f),
            squeezeChinesePunctuation = prefs.getBoolean(
                KEY_SQUEEZE_PUNCT,
                defaults.typography.squeezeChinesePunctuation,
            ),
            textAlignment = prefs.getString(KEY_TEXT_ALIGNMENT, null)
                ?.let { runCatching { TextAlignment.valueOf(it) }.getOrNull() }
                ?: defaults.typography.textAlignment,
        )
        val storedDeviceId = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
            ?: "android-${UUID.randomUUID().toString().replace("-", "").take(10)}".also { generated ->
                prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
            }
        val storedDeviceName = prefs.getString(KEY_DEVICE_NAME, null)?.takeIf { it.isNotBlank() }
            ?: defaultFriendlyDeviceName()
        return AppPreferencesState(
            theme = theme,
            volumeKeyPageTurn = prefs.getBoolean(KEY_VOLUME_TURN, defaults.volumeKeyPageTurn),
            paginationMode = pagination,
            typography = typography,
            deviceId = DeviceId(storedDeviceId),
            deviceName = storedDeviceName,
            keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, defaults.keepScreenOn),
            followSystemDark = prefs.getBoolean(KEY_FOLLOW_SYSTEM_DARK, defaults.followSystemDark),
        )
    }

    private fun defaultFriendlyDeviceName(): String =
        android.os.Build.MODEL?.trim()?.takeIf { it.isNotBlank() } ?: "BanRead 设备"

    private companion object {
        const val PREFS_NAME = "banread_app_prefs"
        const val KEY_THEME = "theme"
        const val KEY_VOLUME_TURN = "volume_key_turn"
        const val KEY_PAGINATION = "pagination_mode"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_FONT_FAMILY = "typo_font_family"
        const val KEY_FONT_SIZE = "typo_font_size"
        const val KEY_LINE_HEIGHT = "typo_line_height"
        const val KEY_PARA_SPACING = "typo_para_spacing"
        const val KEY_MARGIN_DP = "typo_margin_dp"
        const val KEY_SQUEEZE_PUNCT = "typo_squeeze_punct"
        const val KEY_TEXT_ALIGNMENT = "typo_text_alignment"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_FOLLOW_SYSTEM_DARK = "follow_system_dark"
    }
}
