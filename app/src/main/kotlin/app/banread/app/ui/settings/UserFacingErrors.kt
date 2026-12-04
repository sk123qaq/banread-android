package app.banread.app.ui.settings

import app.banread.app.ui.common.friendlyConflictText as commonFriendlyConflictText
import app.banread.app.ui.common.isEndpointFailure as commonIsEndpointFailure
import app.banread.app.ui.common.unwrapFailureText as commonUnwrapFailureText
import app.banread.app.ui.common.userFacingErrorText as commonUserFacingErrorText
import app.banread.app.ui.common.userFacingFailureText as commonUserFacingFailureText
import app.banread.model.AppFailure

internal fun userFacingErrorText(error: Throwable, fallback: String): String =
    commonUserFacingErrorText(error, fallback)

internal fun userFacingFailureText(failure: AppFailure, fallback: String): String =
    commonUserFacingFailureText(failure, fallback)

internal fun friendlyConflictText(message: String): String = commonFriendlyConflictText(message)

internal fun isEndpointFailure(error: Throwable): Boolean = commonIsEndpointFailure(error)

internal fun unwrapFailureText(text: String): String = commonUnwrapFailureText(text)
