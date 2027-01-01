package com.excellence.assistant.gallery

/** Pause/resume state for gallery indexing, read by the service each batch. */
object GalleryController {
    @Volatile
    var running: Boolean = false

    @Volatile
    var paused: Boolean = false

    @Volatile
    var dataAccepted: Boolean = false
}

/** Progress values for the gallery screen. */
object GalleryProgress {
    @Volatile
    var processed: Int = 0

    @Volatile
    var total: Int = 0

    @Volatile
    var running: Boolean = false
}
