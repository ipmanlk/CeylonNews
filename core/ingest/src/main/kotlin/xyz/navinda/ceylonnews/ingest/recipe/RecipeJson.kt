package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.json.Json

/**
 * The decoder every recipe reader and writer shares.
 *
 * Defaults are written so a decoded recipe encodes back to the same values, absent
 * values stay absent, and an unknown field fails decoding instead of being ignored.
 */
object RecipeJson {
    val format: Json = Json {
        encodeDefaults = true
        explicitNulls = false
    }
}
