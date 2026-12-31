package com.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ParserTest {
    @Test
    fun opensCommonArabicAppNames() {
        val command = Parser.parse("افتح يوتيوب")
        assertNotNull(command)
        assertEquals("open", command?.action)
        assertEquals("youtube", Parser.appName(command?.arg.orEmpty()))
    }

    @Test
    fun removesWakePhraseAndArabicPunctuation() {
        val command = Parser.parse("يا نبض، افتح واتساب")
        assertNotNull(command)
        assertEquals("open", command?.action)
        assertEquals("whatsapp", Parser.appName(command?.arg.orEmpty()))
    }

    @Test
    fun understandsMusicRequestsAsPlayback() {
        val command = Parser.parse("شغّل فيروز")
        assertNotNull(command)
        assertEquals("play", command?.action)
        assertEquals("فيروز", command?.arg)
    }

    @Test
    fun understandsPauseCommands() {
        val command = Parser.parse("وقف الموسيقى")
        assertNotNull(command)
        assertEquals("pause", command?.action)
    }

    @Test
    fun normalizesArabicAlefForms() {
        assertEquals("افتح", Parser.normalize("إفتح"))
    }

    @Test
    fun distinguishesLaunchingAnAppFromPlayingMedia() {
        val command = Parser.parse("شغل تطبيق ديسكورد")
        assertNotNull(command)
        assertEquals("open", command?.action)
        assertEquals("discord", Parser.appName(command?.arg.orEmpty()))
    }

    @Test
    fun understandsMorePopularAppAliases() {
        assertEquals("capcut", Parser.appName("كاب كت"))
        assertEquals("netflix", Parser.appName("نتفليكس"))
        assertEquals("chatgpt", Parser.appName("شات جي بي تي"))
    }

    @Test
    fun understandsNavigationStyleOpenRequests() {
        val command = Parser.parse("وديني على انستا")
        assertNotNull(command)
        assertEquals("open", command?.action)
        assertEquals("instagram", Parser.appName(command?.arg.orEmpty()))
    }
}
