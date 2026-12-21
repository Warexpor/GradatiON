package io.github.stardomains3.oxproxion

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RpPromptEngineTest {

    @Test
    fun buildSystemPrompt_llmSkipsThirdPerson() {
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = null,
            persona = "",
            lore = "",
            instruction = "",
            thirdPerson = true,
            showThoughts = false,
            isLlm = true
        )
        assertFalse(prompt.contains("third person", ignoreCase = true))
        assertTrue(prompt.contains("GradatiON"))
    }

    @Test
    fun buildSystemPrompt_includesCharacterName() {
        val char = RpCharacter(id = 1, name = "Mira", personality = "Bold", greeting = "Hi")
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = char,
            persona = "Alex",
            lore = "",
            instruction = "",
            thirdPerson = false,
            showThoughts = false,
            isLlm = false
        )
        assertTrue(prompt.contains("Mira"))
        assertTrue(prompt.contains("Alex"))
        assertTrue(prompt.contains("Bold"))
    }

    @Test
    fun prepareLore_truncatesLongText() {
        val long = "x".repeat(20_000)
        val out = RpPromptEngine.prepareLore(long)
        assertTrue(out.length < long.length)
        assertTrue(out.contains("truncated"))
    }

    @Test
    fun reminderParser_extractsReminder() {
        val parsed = RpReminderParser.parse("Hello _(Reminder: stay tense)_ there")
        assertTrue(parsed.userText.contains("Hello"))
        assertTrue(parsed.userText.contains("there"))
        assertTrue(parsed.reminder?.contains("stay tense") == true)
    }

    @Test
    fun loreCardFieldsKeepSpeechStyleWithTheSetting() {
        val fields = RpPromptEngine.loreCardFields(
            RpCharacter(
                name = "Mira",
                scenario = "docks",
                personality = "bold",
                style = "calls it Greyhaven",
                greeting = "hi",
                prompt = "long",
                instruction = "never lie"
            )
        )
        org.junit.Assert.assertEquals(
            listOf("docks", "bold", "calls it Greyhaven", "hi", "long", "never lie"),
            fields
        )
    }

    @Test
    fun chatNamesUseTheSameFallbacksAsThePrompt() {
        org.junit.Assert.assertEquals("Mira" to "Alex", RpPromptEngine.chatNames("Mira", "Alex"))
        org.junit.Assert.assertEquals("GradatiON" to "the user", RpPromptEngine.chatNames("  ", ""))
    }

    @Test
    fun expandKnownMacrosLeavesABlankNameAlone() {
        org.junit.Assert.assertEquals(
            "Mira owes {{user}}.",
            RpPromptEngine.expandKnownMacros("{{char}} owes {{user}}.", "Mira", "")
        )
        org.junit.Assert.assertEquals(
            "<BOT> owes Alex.",
            RpPromptEngine.expandKnownMacros("<BOT> owes <USER>.", "", "Alex")
        )
    }

    @Test
    fun expandMacros_replacesCardPlaceholders() {
        val out = RpPromptEngine.expandMacros("{{char}} waves at {{ user }}. <BOT> knows <USER>.", "Mira", "Alex")
        org.junit.Assert.assertEquals("Mira waves at Alex. Mira knows Alex.", out)
    }

    @Test
    fun expandMacros_replacesBotPlaceholder() {
        val out = RpPromptEngine.expandMacros(
            "{{bot}} nods. {{ bot }} waits. <bot> sees {{user}}.",
            "Mira",
            "Alex"
        )
        org.junit.Assert.assertEquals("Mira nods. Mira waits. Mira sees Alex.", out)
        org.junit.Assert.assertEquals(
            "Mira owes Alex.",
            RpPromptEngine.expandKnownMacros("{{bot}} owes {{user}}.", "Mira", "Alex")
        )
        org.junit.Assert.assertEquals(
            "{{bot}} owes Alex.",
            RpPromptEngine.expandKnownMacros("{{bot}} owes {{user}}.", "", "Alex")
        )
    }

    @Test
    fun exampleRandomUserIsNotThePersonInThisChat() {
        val alex = RpPromptEngine.expandExampleMacros(
            "{{random_user_1}} meets {{user}}. {{random_user_2}} watches.",
            "Mira",
            "Alex"
        )
        org.junit.Assert.assertEquals("Jordan meets Jordan. Riley watches.", alex)
        val jordan = RpPromptEngine.expandExampleMacros("{{random_user_1}} waves", "Mira", "Jordan")
        org.junit.Assert.assertEquals("Alex waves", jordan)
        org.junit.Assert.assertEquals(
            "Jordan",
            RpPromptEngine.expandMacros("{{random_user_1}}", "Mira", "Alex")
        )
    }

    @Test
    fun expandMacros_keepsADollarOrSlashInTheName() {
        val out = RpPromptEngine.expandMacros("{{char}} owes {{user}}.", "Sam\$1", "Mo\\e")
        org.junit.Assert.assertEquals("Sam\$1 owes Mo\\e.", out)
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Sam\$1"),
            persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false,
            memory = "{{char}} knows {{user}}.",
            userName = "Mo\\e"
        )
        assertTrue(prompt.contains("Sam\$1"))
        assertTrue(prompt.contains("Mo\\e"))
    }

    @Test
    fun buildSystemPrompt_memoryMacrosAndCraft() {
        val char = RpCharacter(id = 1, name = "Mira", scenario = "{{user}} walks into {{char}}'s garage.",
            examplesJson = """[{"user":"hi","char":"*nods*"},{"user":"bye","char":"later"}]""")
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = char, persona = "A pilot", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false,
            memory = "{{user}} owes {{char}} a favor.", userName = "Alex"
        )
        assertTrue(prompt.contains("Alex walks into Mira's garage."))
        assertTrue(prompt.contains("## Memory"))
        assertTrue(prompt.contains("Alex owes Mira a favor."))
        assertTrue(prompt.contains("is Alex."))
        assertTrue("examples on their own lines", prompt.contains("\n  Jordan: bye"))
        assertTrue(prompt.contains("Never speak, act, or decide for the user"))
        assertFalse(prompt.contains("{{"))
    }

    @Test
    fun exampleDialogUsesStandInNotTheRealUser() {
        val char = RpCharacter(
            id = 1, name = "Mira",
            examplesJson = """[{"user":"{{user}} waves","char":"{{char}} waves back at {{random_user_2}}"}]"""
        )
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = char, persona = "A pilot", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false,
            memory = "Keep the promise.", facts = "Others:\n- Dockmaster: runs the night pier",
            userName = "Alex"
        )
        assertTrue(prompt.contains("is Alex."))
        assertTrue(prompt.contains("## Memory"))
        assertTrue(prompt.contains("Keep the promise."))
        assertTrue(prompt.contains("Dockmaster: runs the night pier"))
        assertTrue(prompt.contains("Jordan: Jordan waves"))
        assertTrue(prompt.contains("Mira: Mira waves back at Riley"))
        assertFalse(prompt.contains("Alex: Jordan"))
        assertFalse(prompt.contains("Alex waves"))
    }

    @Test
    fun exampleStandInIsNotTheCharacter() {
        val namedJordan = RpPromptEngine.expandExampleMacros(
            "{{random_user_1}} meets {{user}}. {{char}} watches.",
            "Jordan",
            "Alex"
        )
        org.junit.Assert.assertEquals("Riley meets Riley. Jordan watches.", namedJordan)
        org.junit.Assert.assertEquals(
            "Jordan waves",
            RpPromptEngine.expandExampleMacros("{{user}} waves", "Alex", "Sam")
        )
        org.junit.Assert.assertEquals(
            "Riley",
            RpPromptEngine.expandMacros("{{random_user_1}}", "Jordan", "Alex")
        )
        val char = RpCharacter(
            id = 1, name = "Jordan",
            examplesJson = """[{"user":"{{user}} waves","char":"{{bot}} nods"}]"""
        )
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = char, persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false,
            userName = "Alex"
        )
        assertTrue(prompt.contains("\n  Riley: Riley waves"))
        assertTrue(prompt.contains("\n  Jordan: Jordan nods"))
        assertFalse(prompt.contains("\n  Jordan: Riley waves"))
        assertFalse(prompt.contains("\n  Alex:"))
    }

    @Test
    fun exampleRandomUserInThePromptIsNotThisUser() {
        val char = RpCharacter(
            id = 1, name = "Mira",
            examplesJson = """[{"user":"{{random_user_1}} waves","char":"{{bot}} nods"}]"""
        )
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = char, persona = "A pilot", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false,
            userName = "Jordan"
        )
        assertTrue(prompt.contains("\n  Alex: Alex waves"))
        assertTrue(prompt.contains("\n  Mira: Mira nods"))
        assertFalse(prompt.contains("Jordan waves"))
        assertFalse(prompt.contains("{{"))
    }

    @Test
    fun buildSystemPrompt_expandsMacrosInTheInstruction() {
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira"), persona = "", lore = "",
            instruction = "{{char}} never lies to {{user}}.", thirdPerson = false, showThoughts = false,
            isLlm = false, userName = "Alex"
        )
        assertTrue(prompt.contains("Additional instruction: Mira never lies to Alex."))
        assertFalse(prompt.contains("{{"))
    }

    @Test
    fun buildSystemPrompt_cutsLongMemoryOnALineBreak() {
        val line = "- a fact that matters to the story"
        val memory = (1..400).joinToString("\n") { "$line $it" }
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira"), persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false, memory = memory
        )
        val kept = prompt.substringAfter("## Memory (the user asked to keep this true)\n").substringBefore("\n## Guidelines")
        assertTrue(kept.length <= RpPromptEngine.MEMORY_MAX_CHARS)
        assertTrue("ends on a whole line: $kept", kept.lines().last().matches(Regex("""- a fact that matters to the story \d+""")))
    }

    @Test
    fun buildSystemPrompt_loreHeadingIsEnglishOnly() {
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira"), persona = "", lore = "The docks are grey.", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false
        )
        assertTrue(prompt.contains("World Lore:\nThe docks are grey."))
        assertFalse(prompt.contains("Мир"))
    }

    @Test
    fun buildSystemPrompt_formatFollowsShowThoughts() {
        fun prompt(thoughts: Boolean) = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira"), persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = thoughts, isLlm = false
        )
        assertTrue(prompt(true).contains("(parentheses) for inner thoughts"))
        assertFalse(prompt(true).contains("Do not write inner thoughts"))
        assertTrue(prompt(false).contains("Do not write inner thoughts in parentheses"))
        // No hardcoded voice, jailbreak wall, taboos list, or bracketed slot templates.
        for (word in listOf(" She ", " He ", "dumbass", "smirk", "FULL UNRESTRICTED", "TABOOS", "[what you do]", "[what you say]")) {
            assertFalse(word, prompt(true).contains(word))
            assertFalse(word, prompt(false).contains(word))
        }
    }

    @Test
    fun buildSystemPrompt_isLeanForMinimalCharacterAndLlmMode() {
        val charPrompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Aira", scenario = "Any scenario."),
            persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false
        )
        assertTrue("minimal character prompt should stay compact: ${charPrompt.length}", charPrompt.length < 800)
        assertFalse(charPrompt.contains("FULL UNRESTRICTED"))
        assertFalse(charPrompt.contains("TABOOS"))

        val llmPrompt = RpPromptEngine.buildSystemPrompt(
            character = null, persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = true
        )
        assertTrue("LLM prompt should stay compact: ${llmPrompt.length}", llmPrompt.length < 300)
        assertFalse(llmPrompt.contains("FULL UNRESTRICTED"))
        assertFalse(llmPrompt.contains("TABOOS"))
    }

    @Test
    fun foldOpeningGreeting_keepsWireUserFirstAndPrefixStable() {
        val sys = FlexibleMessage(role = "system", content = JsonPrimitive("You are Mira."))
        val greeting = FlexibleMessage(role = "assistant", content = JsonPrimitive("*Mira waves.*"))
        val u1 = FlexibleMessage(role = "user", content = JsonPrimitive("Hey."))
        val a1 = FlexibleMessage(role = "assistant", content = JsonPrimitive("\"Hi.\""))
        val u2 = FlexibleMessage(role = "user", content = JsonPrimitive("How are you?"))

        val turn1 = RpPromptEngine.foldOpeningGreeting(listOf(sys, greeting, u1))
        val turn2 = RpPromptEngine.foldOpeningGreeting(listOf(sys, greeting, u1, a1, u2))

        assertEquals(1, turn1.foldedCount)
        assertEquals(listOf("system", "user"), turn1.messages.map { it.role })
        assertEquals(listOf("system", "user", "assistant", "user"), turn2.messages.map { it.role })
        assertEquals(turn1.messages[0].content, turn2.messages[0].content)
        val sysText = (turn1.messages[0].content as JsonPrimitive).content
        assertTrue(sysText.contains("## Opening Scene\n*Mira waves.*"))

        // Consecutive leading assistant bubbles join cleanly.
        val cont = FlexibleMessage(role = "assistant", content = JsonPrimitive("\"Come on in.\""))
        val joined = RpPromptEngine.foldOpeningGreeting(listOf(sys, greeting, cont, u1))
        assertEquals(2, joined.foldedCount)
        assertEquals(listOf("system", "user"), joined.messages.map { it.role })
        assertTrue((joined.messages[0].content as JsonPrimitive).content.contains("*Mira waves.*\n\n\"Come on in.\""))

        // Respects maxLeadingAssistantToFold when rewriting a Continue bubble on the greeting.
        val limited = RpPromptEngine.foldOpeningGreeting(listOf(sys, greeting, cont), maxLeadingAssistantToFold = 1)
        assertEquals(1, limited.foldedCount)
        assertEquals(listOf("system", "assistant"), limited.messages.map { it.role })

        // Already user-first chats stay untouched.
        val userFirst = RpPromptEngine.foldOpeningGreeting(listOf(sys, u1))
        assertEquals(0, userFirst.foldedCount)
        assertEquals(listOf(sys, u1), userFirst.messages)
    }

    @Test
    fun continueTurn_isSingleCleanDirectionWithoutMetaUiText() {
        val plain = RpPromptEngine.continueTurn()
        assertFalse(plain.contains("tapped Continue"))
        assertFalse(plain.contains(RpPromptEngine.CONTINUE_USER_TURN))
        assertEquals(RpPromptEngine.CONTINUE_DIRECTION, plain)

        val note = RpPromptEngine.sceneNote("keep it quiet")
        val withNote = RpPromptEngine.continueTurn(note)
        assertTrue(withNote.startsWith(note))
        assertTrue(withNote.endsWith(RpPromptEngine.CONTINUE_DIRECTION))
    }

    @Test
    fun buildSystemPrompt_blankMemoryAddsNoSection() {
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira"), persona = "", lore = "",
            instruction = "", thirdPerson = false, showThoughts = false, isLlm = false, memory = "  "
        )
        assertFalse(prompt.contains("## Memory"))
    }

    @Test
    fun buildSystemPrompt_clipsDefinitionFromTheEnd() {
        val card = "HEAD stays.\n" + "x".repeat(200)
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira", prompt = card),
            persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false,
            definitionCap = 40
        )
        assertTrue(prompt.contains("HEAD stays."))
        assertFalse(prompt.contains("x".repeat(80)))
        assertTrue(prompt.contains("## Guidelines"))
    }

    @Test
    fun rewriteDirective_carriesTheNoteOutOfCharacter() {
        val d = RpPromptEngine.rewriteDirective("  make it shorter  ")
        assertTrue(d.startsWith("(OOC:"))
        assertTrue(d.contains("What to change: make it shorter\n"))
        assertTrue(d.contains("Write only the new version"))
    }

    @Test
    fun craftTellsTheCharacterAPhotoIsInTheScene() {
        val prompt = RpPromptEngine.buildSystemPrompt(
            character = RpCharacter(id = 1, name = "Mira"),
            persona = "", lore = "", instruction = "",
            thirdPerson = false, showThoughts = false, isLlm = false
        )
        assertTrue(prompt.contains("photo is in the scene"))
        assertTrue(RpPromptEngine.PHOTO_TURN.contains("says nothing"))
    }
}
