package com.liuml.apptimelimiter.xposed

import android.media.MediaPlayer
import android.webkit.WebView
import java.util.Collections
import java.util.WeakHashMap

internal data class MediaPauseResult(
    val trackedPlayers: Int,
    val pausedPlayers: Int,
    val webViewsSignaled: Int,
)

/**
 * Best-effort, target-process-only media pause support for the standalone break page.
 *
 * No global media key is sent. Objects are weakly tracked so this layer cannot keep host players
 * or WebViews alive. Playback is not force-resumed; the host app decides what to do on Activity
 * resume, which avoids unexpected sound after a long break.
 */
internal class MediaPauseController(
    private val classLoader: ClassLoader,
    private val constructorHookInstaller: ConstructorHookInstaller,
) {
    private val platformPlayers = Collections.synchronizedMap(WeakHashMap<MediaPlayer, Unit>())
    private val exoPlayers = Collections.synchronizedMap(WeakHashMap<Any, Unit>())
    private val webViews = Collections.synchronizedMap(WeakHashMap<WebView, Unit>())
    private val gatePausedPlatformPlayers = Collections.synchronizedMap(WeakHashMap<MediaPlayer, Unit>())
    private val gatePausedExoPlayers = Collections.synchronizedMap(WeakHashMap<Any, Unit>())
    private val gatePausedWebViews = Collections.synchronizedMap(WeakHashMap<WebView, Unit>())
    private var preOpenGatePauseActive = false
    private var preOpenGatePauseResult = MediaPauseResult(0, 0, 0)

    fun installHooks(): List<String> = buildList {
        hookConstructors(MediaPlayer::class.java) { instance ->
            (instance as? MediaPlayer)?.let { player -> platformPlayers[player] = Unit }
        }.takeIf { it }?.let { add("MediaPlayer") }

        EXO_PLAYER_CLASSES.forEach { className ->
            val playerClass = runCatching {
                Class.forName(className, false, classLoader)
            }.getOrNull() ?: return@forEach
            hookConstructors(playerClass) { instance ->
                if (instance != null) exoPlayers[instance] = Unit
            }.takeIf { it }?.let { add(className.substringAfterLast('.')) }
        }

        hookConstructors(WebView::class.java) { instance ->
            (instance as? WebView)?.let { webView -> webViews[webView] = Unit }
        }.takeIf { it }?.let { add("WebView") }
    }

    fun pauseCommonMedia(): MediaPauseResult {
        var trackedPlayers = 0
        var pausedPlayers = 0
        snapshot(platformPlayers).forEach { player ->
            trackedPlayers++
            val playing = runCatching { player.isPlaying }.getOrDefault(false)
            if (playing && runCatching { player.pause() }.isSuccess) pausedPlayers++
        }
        snapshot(exoPlayers).forEach { player ->
            trackedPlayers++
            if (pauseExoPlayer(player)) pausedPlayers++
        }
        var webViewsSignaled = 0
        snapshot(webViews).forEach { webView ->
            if (
                runCatching {
                    webView.evaluateJavascript(PAUSE_WEB_MEDIA_SCRIPT, null)
                }.isSuccess
            ) {
                webViewsSignaled++
            }
        }
        return MediaPauseResult(trackedPlayers, pausedPlayers, webViewsSignaled)
    }

    @Synchronized
    fun pauseForPreOpenGate(): MediaPauseResult {
        if (preOpenGatePauseActive) return preOpenGatePauseResult
        preOpenGatePauseActive = true
        var trackedPlayers = 0
        var pausedPlayers = 0
        var webViewsSignaled = 0

        snapshot(platformPlayers).forEach { player ->
            trackedPlayers++
            if (runCatching { player.isPlaying }.getOrDefault(false) &&
                runCatching { player.pause() }.isSuccess
            ) {
                gatePausedPlatformPlayers[player] = Unit
                pausedPlayers++
            }
        }
        snapshot(exoPlayers).forEach { player ->
            trackedPlayers++
            if (isExoPlayerPlaying(player) && pauseExoPlayer(player)) {
                gatePausedExoPlayers[player] = Unit
                pausedPlayers++
            }
        }
        snapshot(webViews).forEach { webView ->
            if (runCatching { webView.evaluateJavascript(PAUSE_WEB_MEDIA_SCRIPT, null) }.isSuccess) {
                gatePausedWebViews[webView] = Unit
                webViewsSignaled++
            }
        }
        return MediaPauseResult(trackedPlayers, pausedPlayers, webViewsSignaled).also {
            preOpenGatePauseResult = it
        }
    }

    @Synchronized
    fun resumeAfterPreOpenGate(): Int {
        if (!preOpenGatePauseActive) return 0
        preOpenGatePauseActive = false
        var resumed = 0
        snapshot(gatePausedPlatformPlayers).forEach { player ->
            if (runCatching { player.start() }.isSuccess) resumed++
            gatePausedPlatformPlayers.remove(player)
        }
        snapshot(gatePausedExoPlayers).forEach { player ->
            if (resumeExoPlayer(player)) resumed++
            gatePausedExoPlayers.remove(player)
        }
        snapshot(gatePausedWebViews).forEach { webView ->
            if (runCatching { webView.evaluateJavascript(RESUME_WEB_MEDIA_SCRIPT, null) }.isSuccess) resumed++
            gatePausedWebViews.remove(webView)
        }
        preOpenGatePauseResult = MediaPauseResult(0, 0, 0)
        return resumed
    }

    private fun pauseExoPlayer(player: Any): Boolean {
        val playerClass = player.javaClass
        val isPlaying = runCatching {
            playerClass.methods.firstOrNull {
                it.name == "isPlaying" && it.parameterTypes.isEmpty()
            }?.invoke(player) as? Boolean
        }.getOrNull() ?: runCatching {
            playerClass.methods.firstOrNull {
                it.name == "getPlayWhenReady" && it.parameterTypes.isEmpty()
            }?.invoke(player) as? Boolean
        }.getOrNull() ?: false
        if (!isPlaying) return false
        val pauseMethod = playerClass.methods.firstOrNull {
            it.name == "pause" && it.parameterTypes.isEmpty()
        }
        if (pauseMethod != null && runCatching { pauseMethod.invoke(player) }.isSuccess) {
            return true
        }
        val setPlayWhenReady = playerClass.methods.firstOrNull {
            it.name == "setPlayWhenReady" &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == Boolean::class.javaPrimitiveType
        } ?: return false
        return runCatching { setPlayWhenReady.invoke(player, false) }.isSuccess
    }

    private fun isExoPlayerPlaying(player: Any): Boolean {
        val playerClass = player.javaClass
        return runCatching {
            playerClass.methods.firstOrNull {
                it.name == "isPlaying" && it.parameterTypes.isEmpty()
            }?.invoke(player) as? Boolean
        }.getOrNull() ?: runCatching {
            playerClass.methods.firstOrNull {
                it.name == "getPlayWhenReady" && it.parameterTypes.isEmpty()
            }?.invoke(player) as? Boolean
        }.getOrNull() ?: false
    }

    private fun resumeExoPlayer(player: Any): Boolean {
        val playerClass = player.javaClass
        val setPlayWhenReady = playerClass.methods.firstOrNull {
            it.name == "setPlayWhenReady" &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == Boolean::class.javaPrimitiveType
        }
        if (setPlayWhenReady != null &&
            runCatching { setPlayWhenReady.invoke(player, true) }.isSuccess
        ) return true
        val play = playerClass.methods.firstOrNull {
            it.name == "play" && it.parameterTypes.isEmpty()
        } ?: return false
        return runCatching { play.invoke(player) }.isSuccess
    }

    private fun hookConstructors(
        targetClass: Class<*>,
        onCreated: (Any?) -> Unit,
    ): Boolean = constructorHookInstaller.hook(targetClass, onCreated)

    private fun <T : Any> snapshot(source: MutableMap<T, Unit>): List<T> =
        synchronized(source) { source.keys.toList() }

    private companion object {
        val EXO_PLAYER_CLASSES = listOf(
            "androidx.media3.exoplayer.ExoPlayerImpl",
            "com.google.android.exoplayer2.ExoPlayerImpl",
            "com.google.android.exoplayer2.SimpleExoPlayer",
        )
        const val PAUSE_WEB_MEDIA_SCRIPT =
            "(()=>{window.__timeStopGateMedia=[...document.querySelectorAll('video,audio')].filter(e=>!e.paused);window.__timeStopGateMedia.forEach(e=>e.pause())})()"
        const val RESUME_WEB_MEDIA_SCRIPT =
            "(()=>{(window.__timeStopGateMedia||[]).forEach(e=>{try{e.play()}catch(_){}});window.__timeStopGateMedia=[]})()"
    }
}
