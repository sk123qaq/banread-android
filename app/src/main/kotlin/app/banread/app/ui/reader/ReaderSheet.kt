package app.banread.app.ui.reader

enum class ReaderSheet {
    NONE,
    TYPOGRAPHY,
    THEME,
    MORE,
    TOC,
    SEARCH,
}

fun ReaderSheet.panelHeightFraction(): Float? = when (this) {
    ReaderSheet.TYPOGRAPHY -> 0.46f
    ReaderSheet.THEME -> 0.50f
    ReaderSheet.MORE -> 0.56f
    ReaderSheet.NONE, ReaderSheet.TOC, ReaderSheet.SEARCH -> null
}
