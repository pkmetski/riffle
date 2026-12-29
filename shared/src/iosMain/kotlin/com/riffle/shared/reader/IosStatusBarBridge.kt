package com.riffle.shared.reader

/**
 * Bridges reader/app chrome state to the iOS host so the system status bar tracks it:
 *  - hidden / shown in step with immersive-mode chrome (matches Android's
 *    `ImmersiveModeState.hide()` / `show()`), and
 *  - light vs dark content colour in step with the resolved app-chrome theme (matches Android's
 *    `isAppearanceLightStatusBars = !isDark` in MainActivity).
 *
 * ContentView.swift registers a [Listener] (an `ObservableObject`) and applies SwiftUI's
 * `.statusBarHidden()` and `.preferredColorScheme()` modifiers from the published state. The last
 * value is replayed to a newly-registered listener so the bar is correct on first appearance.
 * Thread safety: Compose runs on the main thread on iOS, so listeners are invoked on the main thread.
 */
object IosStatusBarBridge {

    interface Listener {
        fun onHiddenChanged(hidden: Boolean)
        fun onLightContentChanged(lightContent: Boolean)
    }

    private var listener: Listener? = null
    private var lastHidden = false
    private var lastLightContent = false

    fun setListener(listener: Listener?) {
        this.listener = listener
        listener?.onHiddenChanged(lastHidden)
        listener?.onLightContentChanged(lastLightContent)
    }

    internal fun setHidden(hidden: Boolean) {
        lastHidden = hidden
        listener?.onHiddenChanged(hidden)
    }

    internal fun setLightContent(lightContent: Boolean) {
        lastLightContent = lightContent
        listener?.onLightContentChanged(lightContent)
    }
}
