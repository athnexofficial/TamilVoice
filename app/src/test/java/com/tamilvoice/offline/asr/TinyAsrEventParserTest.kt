package com.tamilvoice.offline.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyAsrEventParserTest {

    @Test
    fun parsesCommitPartialReplaceAndEou() {
        val json = """
            [
              {"type":"commit","words":[{"text":"வணக்கம்","start":0.10,"end":0.60},{"text":",","start":0.60,"end":0.65,"join":true}]},
              {"type":"partial","open":[{"text":"எப்படி","start":0.70,"end":1.00}],"tail":[{"text":"இருக்கிறீர்கள்","start":1.00,"end":1.50}]},
              {"type":"eou","at":1.55,"p":0.92}
            ]
        """.trimIndent()

        val events = TinyAsrEventParser.parseEvents(json)
        assertEquals(3, events.size)
        assertTrue(events[0] is AsrEvent.Commit)
        assertTrue(events[1] is AsrEvent.Partial)
        assertTrue(events[2] is AsrEvent.EndOfUtterance)

        val state = SessionTranscriptState()
        state.applyEvents(events)
        assertEquals("வணக்கம்,", state.committedText())
        assertEquals(" எப்படி இருக்கிறீர்கள்", state.partialText())
    }

    @Test
    fun replaceEventFormatsParagraphsFromTinypar() {
        val state = SessionTranscriptState()
        state.applyEvents(
            TinyAsrEventParser.parseEvents(
                """[{"type":"commit","words":[{"text":"வணக்கம்","start":0.0,"end":0.5}]}]"""
            )
        )
        assertEquals("வணக்கம்", state.committedText())

        state.applyEvents(
            TinyAsrEventParser.parseEvents(
                """[{"type":"replace","words":[{"text":"வணக்கம்.","start":0.0,"end":0.5},{"text":"\n\n","start":0.5,"end":0.5,"join":true},{"text":"நன்றி.","start":0.6,"end":1.0}]}]"""
            )
        )
        assertEquals("வணக்கம்.\n\nநன்றி.", state.committedText())
        assertEquals("", state.partialText())
    }

    @Test
    fun formatsFileWordArrayWithJoinTokens() {
        val words = TinyAsrEventParser.parseWordArray(
            """[{"text":"தமிழ்","start":0.0,"end":0.4},{"text":"மொழி","start":0.4,"end":0.9},{"text":"!","start":0.9,"end":1.0,"join":true}]"""
        )
        assertEquals("தமிழ் மொழி!", TinyAsrEventParser.formatWords(words))
    }
}
