package app.grappin.data

/** What to do with a link that is already pending, being downloaded or downloaded (see the dupes package). */
enum class DuplicatePolicy { ASK, SKIP, KEEP_BOTH, OVERWRITE }
