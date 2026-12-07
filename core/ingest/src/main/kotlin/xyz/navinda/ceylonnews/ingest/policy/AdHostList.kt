package xyz.navinda.ceylonnews.ingest.policy

/** The bundled ad and tracker domains, generated from the pinned MIT host list. */
object AdHostList {
    val domains: Set<String> by lazy {
        val stream = checkNotNull(AdHostList::class.java.getResourceAsStream("/ad-hosts.txt")) {
            "ad_host_list_missing"
        }
        stream.bufferedReader().useLines { lines ->
            lines.map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toCollection(sortedSetOf())
        }
    }
}
