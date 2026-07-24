package com.bobbyspeak.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Mirrors the extension's `acceptPolish` tests so the two surfaces reject the
 * same model misbehaviour.
 */
class BobbyModelResponseTest {

    @Test
    fun `wrapping straight quotes are removed`() {
        assertEquals("Hello there.", stripEnclosingQuotes("\"Hello there.\""))
    }

    @Test
    fun `wrapping curly quotes are removed`() {
        assertEquals("Hello there.", stripEnclosingQuotes("“Hello there.”"))
    }

    @Test
    fun `quotes inside the sentence are left alone`() {
        assertEquals(
            "She said \"hello\" back.",
            stripEnclosingQuotes("She said \"hello\" back.")
        )
    }

    @Test
    fun `an unmatched leading quote is not stripped`() {
        assertEquals("\"Hello there.", stripEnclosingQuotes("\"Hello there."))
    }

    @Test
    fun `surrounding whitespace goes too`() {
        assertEquals("Hello.", stripEnclosingQuotes("  \n \"Hello.\"  "))
    }

    @Test
    fun `a corrected sentence of similar length is accepted`() {
        assertEquals(
            "Hello there, world.",
            acceptPolish("Hello there, world.", "hello there world")
        )
    }

    @Test
    fun `a rambling answer is rejected`() {
        val rambling = "padding ".repeat(50)

        assertNull(acceptPolish(rambling, "hello world"))
    }

    @Test
    fun `a truncated answer is rejected`() {
        assertNull(acceptPolish("Hel", "hello there world, this is a long sentence"))
    }

    @Test
    fun `an empty answer is rejected`() {
        assertNull(acceptPolish("   ", "hello world"))
    }

    @Test
    fun `short inputs are allowed the fixed headroom`() {
        // The 60-character allowance exists so punctuating a two-word
        // utterance is not mistaken for the model rambling.
        assertEquals("Hi.", acceptPolish("Hi.", "hi"))
    }
}
