package xyz.navinda.ceylonnews.ingest.engine.list

import xyz.navinda.ceylonnews.ingest.recipe.Card

/**
 * Card cleaning for callers outside this package. A stored story keeps the publisher's
 * raw title and excerpt, so a changed `card` part can be applied to them again with the
 * same rules the list runner uses.
 */
object CardText {
    fun title(raw: String?, card: Card): String = CardRules.title(raw, card)

    fun excerpt(raw: String?, card: Card): String? = CardRules.excerpt(raw, card)
}
