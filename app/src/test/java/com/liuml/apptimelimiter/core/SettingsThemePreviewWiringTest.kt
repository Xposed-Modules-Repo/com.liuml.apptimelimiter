package com.liuml.apptimelimiter.core

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the production failure routes without deliberately breaking device storage. */
class SettingsThemePreviewWiringTest {
    private val source = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "app/src/main/java/com/liuml/apptimelimiter/MainActivity.kt") }
        .first { it.isFile }.readText()

    @Test fun bothRejectedSavesKeepTheEditorAndThePreviewUntouched() {
        val save = source.substringAfter("onSave = saveSettings@{", "")
        val beforeCommit = save.substringBefore("val savedSettings = repository.getGlobalSettings()")
        val mutation = beforeCommit.substringAfter("val previousSettings = repository.getGlobalSettings()", "")
        assertTrue("Both the launcher-icon and preference failures must return to the editor",
            Regex("return@saveSettings").findAll(mutation).count() == 2)
        assertFalse("An unsuccessful save must not replace the active theme", "onThemeChanged(" in beforeCommit)
        assertFalse("An unsuccessful save must not dismiss the draft", "showSettings = false" in beforeCommit)
        assertFalse("An unsuccessful save must not clear the active preview", "onThemePreviewChanged(" in beforeCommit)
    }

    @Test fun discardingTheDraftDoesNotPromoteAFailedWriteToTheConfirmedTheme() {
        val dialogCall = source.substringAfter("initialSettings = settingsDialogSeed,", "")
            .substringBefore("onThemePreviewChange =")
        assertTrue("Closing settings only unmounts the draft preview",
            "onDismiss = { showSettings = false }" in dialogCall)
        assertFalse("Dismissal cannot promote a possibly failed write from an in-memory read",
            "onThemeChanged(" in dialogCall)
        assertTrue("Current preview is cleared when its setting page unmounts",
            "onDispose { onThemePreviewChange(null) }" in source)
        assertTrue("Opening settings seeds theme selectors from the last confirmed values",
            "themeMode = savedThemeMode" in source && "themeColor = savedThemeColor" in source)
    }

    @Test fun recreationUsesTheRetainedFailureBoundaryAndConfirmedSaveOrImportClearsIt() {
        assertTrue("Activity recreation must pass the fresh settings read through the retained boundary",
            "ViewModelProvider(this)[SettingsThemeActivitySession::class.java]" in source &&
                "themeSession.writeBoundary.visibleAuthority(readSettingsTheme { initialSettings })" in source)
        assertTrue("Capture the post-failure cache and the confirmed presentation separately",
            "themeSession.writeBoundary.rejectedSave(" in source &&
                "after = readSettingsTheme(ruleRepository::getGlobalSettings)" in source)
        assertTrue("The successful save and import apply confirmed values through the shared callback",
            "themeSession.writeBoundary.confirmedChange()" in source &&
                "onThemeChanged(savedSettings.themeMode, savedSettings.themeColor)" in source &&
                "readCurrentTheme = { readSettingsTheme(ruleRepository::getGlobalSettings) }" in source &&
                "onThemeChanged(currentTheme.mode, currentTheme.color)" in source)
    }

    @Test fun importSuccessPublishesInsideIoAndSettlesBeforeTheCancellableRefresh() {
        val import = source.substringAfter("title = localizedText(context, \"导入配置预览\"", "")
        val transaction = import.substringAfter("val result = withContext(Dispatchers.IO) {", "")
            .substringBefore("if (result !is PortableBackupOperationResult.Failure)")
        assertTrue("A successful synchronous transaction must publish before returning to the screen job",
            Regex("portableBackupRepository\\.import\\(preview\\).*?if \\(imported is PortableBackupOperationResult\\.Success\\) \\{\\s*themeSession\\.importOrder\\.publishCommit\\(importToken\\)",
                RegexOption.DOT_MATCHES_ALL).containsMatchIn(transaction))
        val settle = source.substringAfter("LaunchedEffect(backupImportOrder.lastCommit) {", "")
            .substringBefore("val refreshed = withContext")
        assertTrue("A receipt must be consumed once and replace the old draft before any suspending refresh",
            "if (!themeSession.importOrder.isPendingCommit(receipt)) return@LaunchedEffect" in settle &&
                "onThemeChanged(currentTheme.mode, currentTheme.color)" in settle &&
                "settingsDrafts.removeState(settingsDraftKey)" in settle &&
                "settingsDraftRevision++" in settle && "themeSession.importOrder.acknowledgeCommit(receipt)" in settle)
        assertTrue("A restored draft with a pending receipt must not start its preview",
            "if (showSettings && !committedBackupImportPending" in source)
    }

    @Test fun importOwnsTheSaveBoundaryFromClickThroughConfirmedTheme() {
        val save = source.substringAfter("onSave = saveSettings@{", "")
            .substringBefore("val previousSettings = repository.getGlobalSettings()")
        assertTrue("Reject the settings save before any icon or preference mutation",
            "if (!themeSession.importOrder.canSaveSettings(" in save && "return@saveSettings" in save)
        val import = source.substringAfter("title = localizedText(context, \"导入配置预览\"", "")
            .substringBefore("Text(localizedText(context, \"替换并导入\"")
        assertTrue("Acquire the identity before dispatching and release only on job completion or acknowledgment",
            import.indexOf("val importToken = themeSession.importOrder.tryBegin() ?: return@importClick")
                .let { it >= 0 && it < import.indexOf("screenScope.launch") } &&
                ".invokeOnCompletion { themeSession.importOrder.completeJob(importToken) }" in import)
        val settle = source.substringAfter("LaunchedEffect(backupImportOrder.lastCommit) {", "")
            .substringBefore("val refreshed = withContext")
        assertTrue("The theme must be updated before acknowledging the receipt and allowing another save",
            settle.indexOf("onThemeChanged(currentTheme.mode, currentTheme.color)")
                .let { it >= 0 && it < settle.indexOf("themeSession.importOrder.acknowledgeCommit(receipt)") })
    }

    @Test fun saveCallbackComparesItsRenderedDraftAgainstTheLiveRevisionBeforeAnyMutation() {
        val save = source.substringAfter("onSave = saveSettings@{", "")
            .substringBefore("val previousSettings = repository.getGlobalSettings()")
        assertTrue("A dispatched callback must retain its own draft identity and re-read the live generation",
            "val renderedSettingsDraftRevision = settingsDraftRevision" in source &&
                "val currentRevision = settingsDraftRevision" in save &&
                "canSaveSettings(renderedSettingsDraftRevision, currentRevision)" in save &&
                "return@saveSettings" in save)
        val settle = source.substringAfter("LaunchedEffect(backupImportOrder.lastCommit) {", "")
            .substringBefore("val refreshed = withContext")
        assertTrue("The old generation must become invalid before releasing import ownership",
            settle.indexOf("settingsDraftRevision++").let {
                it >= 0 && it < settle.indexOf("themeSession.importOrder.acknowledgeCommit(receipt)")
            })
    }
}
