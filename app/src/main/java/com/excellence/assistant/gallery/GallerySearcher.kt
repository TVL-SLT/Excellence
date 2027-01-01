package com.excellence.assistant.gallery

import com.excellence.assistant.memory.GalleryEntity

/**
 * Ranks indexed photos by keyword match; ties broken by newest first.
 */
object GallerySearcher {

    fun rank(items: List<GalleryEntity>, query: String): List<GalleryEntity> {
        val tokens = query.lowercase()
            .split(Regex("[^a-z0-9']+"))
            .filter { it.length > 2 }
        if (tokens.isEmpty()) return items.sortedByDescending { it.date }
        return items.map { item ->
            val haystack = (item.caption + " " + item.keywords).lowercase()
            item to tokens.count { haystack.contains(it) }
        }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<GalleryEntity, Int>> { it.second }
                    .thenByDescending { it.first.date }
            )
            .map { it.first }
    }
}
