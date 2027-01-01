package com.nuvio.app.youtube

/** Who made the videos opened last, for a card on Discord. */
internal object OneTubeAbout {
    private val known = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 50
    }

    @Synchronized fun note(videoId: String, author: String?) { if (!author.isNullOrBlank()) known[videoId] = author }
    @Synchronized fun author(videoId: String): String = known[videoId].orEmpty()
}
