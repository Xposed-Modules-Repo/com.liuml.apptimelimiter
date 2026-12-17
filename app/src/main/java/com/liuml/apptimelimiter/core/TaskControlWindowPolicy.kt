package com.liuml.apptimelimiter.core

internal enum class TaskControlWindow {
    FULLSCREEN, FREEFORM, SPLIT_SCREEN, PICTURE_IN_PICTURE, UNKNOWN
}

internal object TaskControlWindowPolicy {
    private val configurationMode = Regex("\\bmWindowingMode=([a-zA-Z0-9_-]+)")

    /** Only positively identified fullscreen and freeform tasks can host an opaque control page. */
    fun classify(mode: Int, multiWindow: Boolean, pictureInPicture: Boolean, configuration: String): TaskControlWindow {
        val name = configurationMode.find(configuration)?.groupValues?.get(1)
        return when {
            pictureInPicture || mode == 2 || name == "pinned" -> TaskControlWindow.PICTURE_IN_PICTURE
            mode in 3..4 || mode == 6 || name in setOf("split-screen-primary", "split-screen-secondary", "multi-window") ->
                TaskControlWindow.SPLIT_SCREEN
            mode == 5 || name == "freeform" || name == "zoom" -> TaskControlWindow.FREEFORM
            !multiWindow && (mode == 1 || name == "fullscreen") -> TaskControlWindow.FULLSCREEN
            else -> TaskControlWindow.UNKNOWN
        }
    }

    fun canUseSameTask(window: TaskControlWindow): Boolean =
        window == TaskControlWindow.FULLSCREEN || window == TaskControlWindow.FREEFORM

    fun canUseSeparateTask(current: TaskControlWindow, launchWindow: TaskControlWindow): Boolean =
        current == TaskControlWindow.FULLSCREEN && launchWindow == TaskControlWindow.FULLSCREEN
}
