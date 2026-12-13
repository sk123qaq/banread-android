package app.banread.app.data

import app.banread.model.ReaderTheme
import app.banread.model.TypographyProfile
import app.banread.reader.PaginationMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
