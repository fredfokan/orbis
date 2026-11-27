package io.github.fredfokan.orbis

import android.service.dreams.DreamService

/** Économiseur d'écran : enchaîne les scénarios en boucle, sans interface. */
class OrbisDream : DreamService() {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val v = OrbisView(this, demo = true)
        setContentView(v)
        v.startDemo()
    }
}
