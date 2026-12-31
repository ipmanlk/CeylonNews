package xyz.navinda.ceylonnews.data.model

/** How article and feed images may use the network. */
enum class ImageLoading(val value: String) {
    Always("always"),

    UnmeteredOnly("unmetered_only"),

    Never("never");

    companion object {
        fun fromValue(value: String?): ImageLoading =
            entries.firstOrNull { it.value == value } ?: Always
    }
}

/** Whether a video player is created with the article or after a tap. */
enum class VideoLoading(val value: String) {
    WithArticle("with_article"),

    TapToLoad("tap_to_load");

    companion object {
        fun fromValue(value: String?): VideoLoading =
            entries.firstOrNull { it.value == value } ?: WithArticle
    }
}
