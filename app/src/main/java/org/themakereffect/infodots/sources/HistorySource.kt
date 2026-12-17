package org.themakereffect.infodots.sources

import org.themakereffect.infodots.engine.PanelEngine
import org.themakereffect.infodots.engine.PanelSource
import org.themakereffect.infodots.engine.Priority
import org.themakereffect.infodots.history.ArtHistory
import org.themakereffect.infodots.render.ArtFrame
import org.themakereffect.infodots.settings.Settings
import org.themakereffect.infodots.settings.ShowMode

/**
 * Shows saved covers: either one chosen cover, or a slideshow through all of them.
 *
 * Its priority depends on the "Live music takes over" setting: below now-playing
 * (music interrupts it, and it comes back when the music stops), or above it.
 */
class HistorySource(private val history: ArtHistory) : PanelSource {
    override val id = "saved-covers"
    override val priority: Int
        get() = if (settings.musicTakesOver) Priority.SAVED_COVERS else Priority.SAVED_COVERS_OVER_MUSIC

    private var engine: PanelEngine? = null
    private var settings = Settings()
    private var currentId: String? = null // the slideshow's current cover

    override fun start(engine: PanelEngine, settings: Settings) {
        this.engine = engine
        this.settings = settings
        show()
    }

    override fun onSettingsChanged(settings: Settings) {
        this.settings = settings
        show()
    }

    override fun stop() {
        engine?.handler?.removeCallbacks(nextSlide)
        engine = null
    }

    /** Puts up whatever the current mode asks for. */
    private fun show() {
        val e = engine ?: return
        e.handler.removeCallbacks(nextSlide)
        when (settings.showMode) {
            ShowMode.NOW_PLAYING -> e.clear(id)
            ShowMode.ONE -> if (!offerCover(settings.pinnedId)) e.clear(id)
            ShowMode.SLIDESHOW -> {
                // Redraw the current slide (e.g. after a boost change) rather than skipping ahead,
                // unless it's no longer in the slideshow (e.g. a different artist was picked).
                val stillIn = slides().any { it.id == currentId }
                val shown = stillIn && currentId?.let { offerCover(it) } ?: false
                if (shown) e.handler.postDelayed(nextSlide, settings.slideSeconds * 1000L) else nextSlide.run()
            }
        }
    }

    /** The covers in the slideshow, in play order. */
    private fun slides(): List<ArtHistory.Entry> {
        // Same order as the list on screen: newest first, or artist by artist.
        val all = history.entries.value
        val ordered = if (settings.groupByArtist) ArtHistory.groupByArtist(all).flatMap { it.second } else all
        // One artist only, if chosen. If that artist has no covers left, play them all instead.
        if (settings.slideArtist.isBlank()) return ordered
        val key = ArtHistory.artistKey(settings.slideArtist)
        return ordered.filter { ArtHistory.artistKey(it.artist) == key }.ifEmpty { ordered }
    }

    private val nextSlide: Runnable = Runnable {
        val e = engine ?: return@Runnable
        val list = slides()
        if (list.isEmpty()) {
            e.clear(id)
        } else {
            val next = if (settings.shuffle && list.size > 1) {
                list.filter { it.id != currentId }.random()
            } else {
                // Through the list, then round again. Looked up by id so new covers don't throw it off.
                val pos = list.indexOfFirst { it.id == currentId }
                list[(pos + 1) % list.size]
            }
            currentId = next.id
            offerCover(next.id)
        }
        e.handler.postDelayed(nextSlide, settings.slideSeconds * 1000L)
    }

    /** Draws a saved cover at panel size and offers it. False if it couldn't be loaded. */
    private fun offerCover(coverId: String): Boolean {
        val e = engine ?: return false
        if (coverId.isEmpty()) return false
        val art = history.load(coverId) ?: return false
        e.offer(id, ArtFrame.build(art, settings.width, settings.height, settings.saturationOrNull))
        return true
    }
}
