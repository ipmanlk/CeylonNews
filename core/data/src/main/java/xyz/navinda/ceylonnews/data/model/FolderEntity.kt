package xyz.navinda.ceylonnews.data.model

/** A user-named folder that saved articles can be filed into. */
data class FolderEntity(
    val folderId: String,
    val name: String,
    val createdAt: Long
)
