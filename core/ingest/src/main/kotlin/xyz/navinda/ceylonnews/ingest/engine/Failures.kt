package xyz.navinda.ceylonnews.ingest.engine

/**
 * Why a request, list or article failed.
 *
 * [isRecipeProblem] is true when the recipe itself is probably broken. Those kinds
 * count towards the early bundle check, which fetches a fix sooner.
 */
enum class FailureKind(val isRecipeProblem: Boolean) {
    OFFLINE(false),
    TIMEOUT(false),
    NETWORK(false),
    HTTP(false),
    RATE_LIMITED(false),
    ROBOTS(false),
    BOT_CHECK(false),
    NEEDS_FOREGROUND(false),
    TOO_LARGE(false),
    OTHER_DOMAIN(false),
    WRONG_TYPE(true),
    NO_ITEMS(true),
    NO_BODY(true),
    CHECKS_FAILED(true),
    REFETCH(false)
}

/** The scheduler's four priorities. A lower lane never delays a waiting higher one. */
enum class Lane {
    TAP,
    SCROLL,
    REFRESH,
    BACKGROUND
}
