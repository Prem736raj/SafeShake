package com.premraj.safeshake.emergency

/** Release the GPS follow-up after the last initial request, independently of carrier callbacks. */
internal class SmsSubmissions(size: Int, private val complete: (Boolean) -> Unit) {
    private val handled = BooleanArray(size)
    private var pending = size
    private var anySubmitted = false

    @Synchronized fun record(index: Int, submitted: Boolean) {
        if (handled[index]) return
        handled[index] = true
        anySubmitted = anySubmitted || submitted
        if (--pending == 0) complete(anySubmitted)
    }
}
