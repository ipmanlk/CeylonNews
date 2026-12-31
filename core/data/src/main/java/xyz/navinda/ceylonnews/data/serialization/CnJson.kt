package xyz.navinda.ceylonnews.data.serialization

import kotlinx.serialization.json.Json

/** The app's JSON configuration for stored and bundled data. */
internal val CnJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}
