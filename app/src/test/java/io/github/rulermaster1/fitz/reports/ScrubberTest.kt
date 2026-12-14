package io.github.rulermaster1.fitz.reports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubberTest {
    private fun s(t: String) = Scrubber.scrub(t)

    @Test fun apiKeys() {
        val keys = listOf(
            "sk-ant-api03-AbCdEfGhIjKlMnOpQrStUvWxYz0123456789",
            "sk-proj-AbCdEfGhIjKlMnOpQrStUvWx",
            "sk-AbCdEfGhIjKlMnOpQrStUvWx12",
            "AIzaSyA1234567890abcdefghijklmnopqrstu",
            "gsk_AbCdEfGhIjKlMnOpQrStUvWx",
            "xai-AbCdEfGhIjKlMnOpQrStUvWx",
            "ghp_AbCdEfGhIjKlMnOpQrStUvWx0123456789",
        )
        keys.forEach { k ->
            val out = s("using key $k now")
            assertFalse("leaked $k → $out", out.contains(k.drop(4).take(10)))
            assertTrue(out, out.contains(Scrubber.KEY))
        }
    }

    @Test fun bearerAndKeyValue() {
        assertEquals("Authorization: Bearer [key]", s("Authorization: Bearer abc.DEF-123_456~xyz"))
        assertEquals("x-api-key=[key]&q=1", Scrubber.secrets("x-api-key=supersecretvalue&q=1"))
        assertTrue(s("\"password\": \"hunter2hunter\"").contains("[key]"))
    }

    @Test fun keepsOrdinaryWords() {
        assertEquals("ask-me and task-runner are fine", s("ask-me and task-runner are fine"))
        assertEquals("Tapping Send in Gmail (step 12 of 60)", s("Tapping Send in Gmail (step 12 of 60)"))
    }

    @Test fun emails() {
        assertEquals("mail [email] now", s("mail jane.doe+work@example.co.uk now"))
    }

    @Test fun urlQueriesStripped() {
        assertEquals("open https://shop.example.com/item/42?[…] please", s("open https://shop.example.com/item/42?ref=abc&user=jane please"))
        assertEquals("https://example.com/a?[…]", s("https://example.com/a#token=xyz"))
        assertEquals("https://example.com/path", s("https://example.com/path"))
    }

    @Test fun cardsAndIban() {
        assertEquals("card [card] ok", s("card 4111 1111 1111 1111 ok"))
        assertEquals("card [card] ok", s("card 4242-4242-4242-4242 ok"))
        assertEquals("iban [iban]", s("iban DE89 3704 0044 0532 0130 00"))
        assertEquals("iban [iban]", s("iban GB29NWBK60161331926819"))
    }

    @Test fun phones() {
        assertEquals("call [phone] now", s("call +1 (555) 123-4567 now"))
        assertEquals("call [phone]", s("call 0301-2345678"))
        assertEquals("call [phone]", s("call +44 20 7946 0958"))
    }

    @Test fun datesVersionsAndSmallNumbersKept() {
        assertEquals("on 2026-12-14 version 0.9.1 api 34", s("on 2026-12-14 version 0.9.1 api 34"))
        assertEquals("pi 3.14159265", s("pi 3.14159265"))
        assertEquals("host [ip]", s("host 192.168.100.200"))
    }

    @Test fun longDigitRuns() {
        assertEquals("otp [number] ref [number]", s("otp 482913 ref 99887766554"))
        assertEquals("code 12345 kept", s("code 12345 kept"))
    }

    @Test fun quotedText() {
        assertEquals("Typing “[text]”", Scrubber.redactQuoted("Typing “hello mom”"))
        assertEquals("Sent \"[text]\" to Dana", Scrubber.redactQuoted("Sent \"see you at 5\" to Dana"))
    }

    @Test fun logLinesKeepHeader() {
        val line = "12-14 10:23:45.123 I/FitzEngine( 4321): user jane@example.com token sk-ant-api03-abcdefghijkl12345"
        val out = Scrubber.scrubLogLine(line)
        assertTrue(out, out.startsWith("12-14 10:23:45.123 I/FitzEngine( 4321): "))
        assertTrue(out, out.contains("[email]") && out.contains("[key]"))
        val many = (1..500).map { "12-14 10:00:00.000 D/T( 1): line $it" }
        val capped = Scrubber.scrubLogLines(many, maxLines = 50)
        assertEquals(50, capped.size)
        assertTrue(capped.last().endsWith("line 500"))
    }
}
