package xyz.navinda.ceylonnews.ingest.net.policy

/** Counts renderer requests and outcomes without retaining publisher URLs. */
class ResourceDiagnostics {
    private val lock = Any()
    private val resources = linkedMapOf<ResourceKey, MutableResourceCounts>()
    private val renders = linkedMapOf<PipelineKey, MutableRenderCounts>()

    fun recordResource(
        sourceId: String,
        language: String,
        type: ResourceType,
        decision: ResourceDecision
    ) = synchronized(lock) {
        val counts = resources.getOrPut(ResourceKey(sourceId, language, type)) {
            MutableResourceCounts()
        }
        when (decision) {
            ResourceDecision.Allow -> counts.allowed += 1

            ResourceDecision.Block -> counts.blocked += 1

            is ResourceDecision.Placeholder -> {
                counts.placeholders += 1
                counts.placeholderBytes += decision.bytes.size
            }
        }
    }

    fun recordRender(sourceId: String, language: String, elapsedMillis: Long, succeeded: Boolean) =
        synchronized(lock) {
            val counts = renders.getOrPut(PipelineKey(sourceId, language)) {
                MutableRenderCounts()
            }
            counts.count += 1
            counts.elapsedMillis += elapsedMillis.coerceAtLeast(0)
            if (!succeeded) counts.failures += 1
        }

    fun snapshot(): ResourceDiagnosticsSnapshot = synchronized(lock) {
        ResourceDiagnosticsSnapshot(
            resources = resources.map { (key, counts) ->
                ResourceCountSnapshot(
                    key.sourceId,
                    key.language,
                    key.type,
                    counts.allowed,
                    counts.blocked,
                    counts.placeholders,
                    counts.placeholderBytes
                )
            },
            renders = renders.map { (key, counts) ->
                RenderCountSnapshot(
                    key.sourceId,
                    key.language,
                    counts.count,
                    counts.failures,
                    counts.elapsedMillis
                )
            }
        )
    }

    private data class ResourceKey(
        val sourceId: String,
        val language: String,
        val type: ResourceType
    )

    private data class PipelineKey(val sourceId: String, val language: String)

    private data class MutableResourceCounts(
        var allowed: Long = 0,
        var blocked: Long = 0,
        var placeholders: Long = 0,
        var placeholderBytes: Long = 0
    )

    private data class MutableRenderCounts(
        var count: Long = 0,
        var failures: Long = 0,
        var elapsedMillis: Long = 0
    )
}

data class ResourceDiagnosticsSnapshot(
    val resources: List<ResourceCountSnapshot>,
    val renders: List<RenderCountSnapshot>
)

data class ResourceCountSnapshot(
    val sourceId: String,
    val language: String,
    val type: ResourceType,
    val allowed: Long,
    val blocked: Long,
    val placeholders: Long,
    val placeholderBytes: Long
)

data class RenderCountSnapshot(
    val sourceId: String,
    val language: String,
    val count: Long,
    val failures: Long,
    val elapsedMillis: Long
)
