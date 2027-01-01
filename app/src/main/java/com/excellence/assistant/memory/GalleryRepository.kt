package com.excellence.assistant.memory

/**
 * Gallery index storage (captions and keywords produced during indexing).
 */
class GalleryRepository(private val db: ExDatabase) {

    private val galleryDao = db.galleryDao()

    suspend fun insert(item: GalleryEntity): Long = galleryDao.insert(item)

    suspend fun all(): List<GalleryEntity> = galleryDao.all()

    suspend fun existingUris(): Set<String> = galleryDao.allUris().toHashSet()

    suspend fun count(): Int = galleryDao.count()

    suspend fun delete(id: Long) = galleryDao.delete(id)

    suspend fun clear() = galleryDao.clear()
}
