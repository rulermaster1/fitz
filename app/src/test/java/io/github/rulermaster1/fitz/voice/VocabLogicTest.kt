package io.github.rulermaster1.fitz.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneticsTest {
    @Test fun keysMatchCommonSpellingVariants() {
        assertEquals(Phonetics.key("Careem"), Phonetics.key("Kareem"))
        assertEquals(Phonetics.key("Phone"), Phonetics.key("Fone"))
        assertEquals(Phonetics.key("Knight"), Phonetics.key("Nite"))
        assertEquals("", Phonetics.key("!!"))
    }

    @Test fun squashAndSimilarity() {
        assertEquals("whatsapp", Phonetics.squash("What's App"))
        assertEquals("cafe", Phonetics.squash("Café"))
        assertEquals(1, Phonetics.levenshtein("kitten", "sitten"))
        assertEquals(1.0, Phonetics.similarity("abc", "abc"), 0.0)
        assertTrue(Phonetics.phraseScore("Ammi", "army") > 0.5)
        assertTrue(Phonetics.phraseScore("Ammi", "spreadsheet") < 0.3)
    }
}

class VocabMatcherTest {
    private val terms = listOf(
        VocabTerm("Daraz", listOf("the rods"), VocabSource.USER),
        VocabTerm("Ammi", listOf("army"), VocabSource.USER),
        VocabTerm("WhatsApp", source = VocabSource.APP),
        VocabTerm("Careem", source = VocabSource.APP),
        VocabTerm("Clock", source = VocabSource.APP),
    )

    @Test fun multiWordSoundsLikeIsConfident() {
        val fixes = VocabMatcher.analyze("order it on the rods please", terms)
        val f = fixes.single()
        assertEquals("Daraz", f.to)
        assertTrue(f.confident)
        assertEquals("order it on Daraz please", VocabMatcher.apply("order it on the rods please", fixes.filter { it.confident }))
    }

    @Test fun singleWordSoundsLikeIsOnlyACandidate() {
        val f = VocabMatcher.analyze("call army now", terms).single()
        assertEquals("Ammi", f.to)
        assertFalse(f.confident)
    }

    @Test fun brandSpacingFixed() {
        val fixes = VocabMatcher.analyze("open what's app and text her", terms)
        assertEquals("open WhatsApp and text her", VocabMatcher.apply("open what's app and text her", fixes.filter { it.confident }))
    }

    @Test fun phoneticNearMissIsCandidate() {
        val fixes = VocabMatcher.analyze("book a ride on Kareem", terms)
        assertEquals("Careem", fixes.single().to)
    }

    @Test fun commonWordsAndExactTermsLeftAlone() {
        assertTrue(VocabMatcher.analyze("what time is it on the clock", terms).none { it.confident })
        assertTrue(VocabMatcher.analyze("Open WhatsApp", terms).isEmpty())
        assertTrue(VocabMatcher.analyze("", terms).isEmpty())
    }
}

class EditLearningTest {
    @Test fun learnsReplacedWord() {
        val l = EditLearning.diff("call army and say hi", "call Ammi and say hi")
        assertEquals(listOf(EditLearning.Learned("Ammi", "army")), l)
    }

    @Test fun learnsMultiWordMishearing() {
        val l = EditLearning.diff("check my order on the rods today", "check my order on Daraz today")
        assertEquals("Daraz", l.single().term)
        assertEquals("the rods", l.single().misheard)
    }

    @Test fun ignoresRewritesAndPureInsertions() {
        assertTrue(EditLearning.diff("send the report to my boss tomorrow", "what's the weather like in Lahore this weekend").isEmpty())
        assertTrue(EditLearning.diff("text Bilal", "text Bilal that I'm late").isEmpty())
        assertTrue(EditLearning.diff("same text", "same text").isEmpty())
    }

    @Test fun ignoresUnrelatedWordSwap() {
        assertTrue(EditLearning.diff("send an email to Sara", "send a message to Sara").isEmpty())
    }
}

class NounExtractorTest {
    @Test fun findsProperNounsNotSentenceStarts() {
        val n = NounExtractor.properNouns("My sister Ayesha lives in Lahore. She loves \"nihari\" and uses WhatsApp. New York is far.")
        assertTrue("Ayesha" in n)
        assertTrue("Lahore" in n)
        assertTrue("nihari" in n)
        assertTrue("WhatsApp" in n)
        assertFalse("My" in n)
        assertFalse("She" in n)
    }

    @Test fun joinsAdjacentCapitals() {
        assertTrue("Gulberg Main Market" in NounExtractor.properNouns("meet me at Gulberg Main Market tonight"))
    }

    @Test fun uncommonWords() {
        val w = NounExtractor.uncommonWords("get biryani from the dhaba and call me")
        assertTrue("biryani" in w && "dhaba" in w)
        assertFalse("call" in w)
    }
}

class PromptAndGuardsTest {
    @Test fun promptListsTermsWithinCap() {
        val terms = (1..200).map { VocabTerm("Term$it") }
        val p = SttPrompts.transcriptionPrompt(terms, maxChars = 120)
        assertTrue(p.startsWith("Names and words I use: Term1, Term2"))
        assertTrue(p.length <= 121)
        assertEquals("", SttPrompts.transcriptionPrompt(emptyList()))
    }

    @Test fun cleanupGuardRejectsRewrites() {
        assertTrue(SttPrompts.plausibleCleanup("call army and tell her I'm late", "Call Ammi and tell her I'm late."))
        assertFalse(SttPrompts.plausibleCleanup("call army and tell her I'm late", "Sure! I can help you call your mother."))
        assertFalse(SttPrompts.plausibleCleanup("hello there", ""))
    }

    @Test fun languageName() {
        assertEquals("Pakistani English", SttPrompts.languageName("en-PK"))
        assertEquals("English", SttPrompts.languageName("en"))
    }
}

class VadTest {
    private fun frame(amp: Int) = ShortArray(320) { if (it % 2 == 0) amp.toShort() else (-amp).toShort() }

    @Test fun stopsAfterSilenceFollowingSpeech() {
        val vad = Vad()
        repeat(10) { assertEquals(Vad.End.NONE, vad.feed(vad.levelDb(frame(30)), 20)) }
        repeat(50) { vad.feed(vad.levelDb(frame(8000)), 20) }
        assertTrue(vad.heard)
        var end = Vad.End.NONE
        var n = 0
        while (end == Vad.End.NONE && n < 200) { end = vad.feed(vad.levelDb(frame(30)), 20); n++ }
        assertEquals(Vad.End.SILENCE, end)
        assertEquals(60, n) // 1.2 s of 20 ms frames
    }

    @Test fun noSpeechTimesOut() {
        val vad = Vad(noSpeechMs = 1000)
        var end = Vad.End.NONE
        var n = 0
        while (end == Vad.End.NONE) { end = vad.feed(vad.levelDb(frame(20)), 20); n++ }
        assertEquals(Vad.End.NO_SPEECH, end)
        assertFalse(vad.heard)
    }

    @Test fun holdModeNeverAutoStops() {
        val vad = Vad(autoStop = false, maxMs = 2000)
        var end = Vad.End.NONE
        while (end == Vad.End.NONE) end = vad.feed(-90.0, 20)
        assertEquals(Vad.End.MAX, end)
    }

    @Test fun wavHeader() {
        val w = Wav.fromPcm(ByteArray(100))
        assertEquals(144, w.size)
        assertEquals("RIFF", String(w, 0, 4))
        assertEquals("WAVE", String(w, 8, 4))
        assertEquals(16000, (w[24].toInt() and 0xff) or ((w[25].toInt() and 0xff) shl 8))
    }
}
