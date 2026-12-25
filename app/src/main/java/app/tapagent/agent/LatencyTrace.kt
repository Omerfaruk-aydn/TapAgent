package app.tapagent.agent

/** Uyandırmadan cihaz eylemine kadar gecikme kalemleri (ms). */
data class TraceMarks(
    val source: String,
    val wakeToCaptureMs: Long?,
    val captureMs: Long?,
    val firstTokenMs: Long?,
    val thinkMs: Long?,
    val totalMs: Long
) {
    fun format(): String = buildString {
        append("kaynak=").append(source)
        if (wakeToCaptureMs != null) append(" wake→mikrofon=").append(wakeToCaptureMs).append("ms")
        if (captureMs != null) append(" asr=").append(captureMs).append("ms")
        if (firstTokenMs != null) append(" ilk_token=").append(firstTokenMs).append("ms")
        if (thinkMs != null) append(" karar+eylem=").append(thinkMs).append("ms")
        append(" toplam=").append(totalMs).append("ms")
    }
}

class LatencyTrace(val source: String, val wakeAt: Long, private val now: () -> Long) {
    var captureStartAt: Long? = null
        private set
    var captureEndAt: Long? = null
        private set
    var thinkStartAt: Long? = null
        private set
    var firstTokenAt: Long? = null
        private set
    var thinkEndAt: Long? = null
        private set
    var doneAt: Long? = null
        private set

    fun markCaptureStart() { captureStartAt = now() }
    fun markCaptureEnd() { captureEndAt = now() }
    fun markThinkStart() { thinkStartAt = now() }
    fun markFirstToken() { if (firstTokenAt == null) firstTokenAt = now() }
    fun markThinkEnd() { thinkEndAt = now() }
    fun finish() {
        doneAt = now()
        if (thinkEndAt == null) thinkEndAt = doneAt
    }

    fun marks(): TraceMarks {
        val end = doneAt ?: now()
        return TraceMarks(
            source = source,
            wakeToCaptureMs = captureStartAt?.let { it - wakeAt },
            captureMs = span(captureStartAt, captureEndAt),
            firstTokenMs = firstTokenAt?.let { it - (thinkStartAt ?: it) },
            thinkMs = span(thinkStartAt, thinkEndAt) ?: (end - (thinkStartAt ?: wakeAt)),
            totalMs = end - wakeAt
        )
    }

    private fun span(a: Long?, b: Long?): Long? = if (a != null && b != null) b - a else null
}
