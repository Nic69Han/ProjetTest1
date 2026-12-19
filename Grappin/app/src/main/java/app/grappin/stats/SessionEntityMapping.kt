package app.grappin.stats

/** A saved session as the screen shows it. */
fun app.grappin.data.SessionEntity.toData(): SessionData {
    val m = SessionCodec.decodeMarkers(markers)
    return SessionData(
        id, startedAt, endedAt, totalBytes, filesCompleted, filesFailed, peakSpeed, avgSpeed,
        SessionCodec.decodeBuckets(samples), m.files, m.pauses, m.limits,
    )
}
