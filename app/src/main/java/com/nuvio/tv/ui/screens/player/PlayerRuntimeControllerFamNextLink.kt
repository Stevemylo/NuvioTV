package com.nuvio.tv.ui.screens.player

import android.widget.Toast
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Nuvio 2: links already tried with "Next link", per movie / episode (kept while the app is open). */
private object FamTriedLinks {
    val byTitle = HashMap<String, MutableSet<String>>()
}

/**
 * Nuvio 2 "Next link": plays the link after the current one in the list the player already has
 * (same order as the Change link list), skipping links already tried for this title.
 */
internal fun PlayerRuntimeController.famNextLink() {
    scope.launch {
        Toast.makeText(context, "Trying the next link...", Toast.LENGTH_SHORT).show()
        loadSourceStreams(forceRefresh = false)
        var polls = 0
        while (_uiState.value.sourceAllStreams.isEmpty() && polls < 30) {
            delay(500)
            polls++
        }
        val state = _uiState.value
        val streams: List<Stream> = state.sourceAllStreams
        if (streams.isEmpty()) {
            Toast.makeText(context, "No other links found", Toast.LENGTH_LONG).show()
            return@launch
        }
        val titleKey = "${contentId}|${currentSeason ?: -1}|${currentEpisode ?: -1}"
        val tried = FamTriedLinks.byTitle.getOrPut(titleKey) { mutableSetOf() }
        val curUrl = currentStreamUrl
        val curHash = state.currentStreamInfoHash
        val curIdx = streams.indexOfFirst { s ->
            (curUrl.isNotBlank() && s.getStreamUrl() == curUrl) ||
                (curHash != null && s.getEffectiveInfoHash().equals(curHash, ignoreCase = true) &&
                    (currentAddonName == null || s.addonName == currentAddonName))
        }
        if (curIdx >= 0) tried += streams[curIdx].sourceFallbackKey()
        val order = if (curIdx >= 0) {
            streams.subList(curIdx + 1, streams.size) + streams.subList(0, curIdx)
        } else streams
        val next = order.firstOrNull { it.sourceFallbackKey() !in tried }
        if (next == null) {
            Toast.makeText(context, "No more links to try", Toast.LENGTH_LONG).show()
            return@launch
        }
        tried += next.sourceFallbackKey()
        beginStreamFallbackSession(next, streams)
        switchToSourceStream(next)
    }
}
