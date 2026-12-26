package xyz.navinda.ceylonnews.ingest.engine.block

/** Counts large article images that can carry document content. */
internal object ArticleImageCounter {
    fun substantiveCount(blocks: List<ArticleContentBlock>): Int = blocks.sumOf { block ->
        when (block) {
            is ArticleContentBlock.Image -> if (
                (block.width ?: 0) >= MIN_SUBSTANTIVE_DIMENSION &&
                (block.height ?: 0) >= MIN_SUBSTANTIVE_DIMENSION
            ) {
                1
            } else {
                0
            }

            is ArticleContentBlock.ListBlock -> block.items.sumOf(::substantiveCount)

            is ArticleContentBlock.Quote -> substantiveCount(block.blocks)

            else -> 0
        }
    }

    private const val MIN_SUBSTANTIVE_DIMENSION = 300
}
