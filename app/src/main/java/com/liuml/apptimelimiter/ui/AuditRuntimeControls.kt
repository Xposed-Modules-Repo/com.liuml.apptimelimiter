package com.liuml.apptimelimiter.ui

/** Shared display spec. The plan, extension, and PIN policies still own all duration limits. */
internal object RuntimeControlSpec {
    const val ACTION_CORNER_DP = 6
    const val ACTION_MIN_HEIGHT_DP = 48
    const val TRACK_DP = 4
    const val THUMB_DP = 20

    fun minutes(value: Long, english: Boolean): String =
        if (english) "$value min" else "$value 分钟"

    fun spokenMinutes(value: Int, english: Boolean): String = when {
        !english -> "$value 分钟"
        value == 1 -> "1 minute"
        else -> "$value minutes"
    }

    fun spokenRange(minimum: Int, maximum: Int, english: Boolean): String = when {
        minimum == maximum -> spokenMinutes(minimum, english)
        english -> "$minimum to $maximum minutes"
        else -> "$minimum 到 $maximum 分钟"
    }
}
