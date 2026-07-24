package com.bobbyspeak.keyboard

/**
 * Post-processing for text-model output, mirroring `acceptPolish` in
 * `src/processing/stages/grammar.ts` so both surfaces reject the same
 * misbehaviour.
 */

/**
 * Models like to wrap their answer in quotes even when told not to. Strips one
 * matched pair of straight or curly quotes, and trims.
 */
internal fun stripEnclosingQuotes(raw: String): String {
    val text = raw.trim()
    if (text.length < 2) return text

    val first = text.first()
    val last = text.last()
    val opensQuote = first == '"' || first == '“'
    val closesQuote = last == '"' || last == '”'
    return if (opensQuote && closesQuote) {
        text.substring(1, text.length - 1).trim()
    } else {
        text
    }
}

/**
 * Guards against a model that ignored the instruction and either rambled or
 * truncated. Returns null when the result is implausible for the input, so the
 * caller can fall back to the raw transcript rather than commit nonsense.
 *
 * The bounds are the extension's: no more than 1.6x plus 60 characters, and no
 * less than half.
 */
internal fun acceptPolish(output: String, input: String): String? {
    val text = stripEnclosingQuotes(output)
    if (text.isEmpty()) return null
    if (text.length > input.length * 1.6 + 60) return null
    if (text.length < input.length * 0.5) return null
    return text
}
