package io.github.stardomains3.oxproxion

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

object RpPromptEngine {
    private val json = Json { ignoreUnknownKeys = true }

    private const val LORE_MAX_CHARS = 12_000
    /** What the prompt keeps of the Memory note and of the Facts; the Memory page counts against it. */
    const val MEMORY_MAX_CHARS = 4_000

    /**
     * Instruction for a "continue" beat. The reply is its own bubble, but the model reads it
     * joined onto the last one, so it has to start where that message ends. It rides in the
     * hidden tail turn ([continueTurn]), never in the system prompt: a system prompt that
     * changes only for Continue breaks the provider prefix cache for the whole request,
     * while the same words at the tail leave the cached prefix byte-identical.
     */
    const val CONTINUE_DIRECTION =
        "(Carry on your last message seamlessly from exactly where it ends: if it stops mid-sentence, " +
            "finish that sentence first; otherwise advance the scene one beat. Write only what comes next, " +
            "without repeating earlier text or acting for the user.)"

    /**
     * The closing turn of a Rewrite: the model has just seen its own reply and gets it back with
     * the user's note. Out of character, so it isn't read as the user's next move in the scene.
     */
    fun rewriteDirective(instruction: String): String =
        "(OOC: Rewrite your last reply above. What to change: ${instruction.trim()}\n" +
            "Keep everything the change doesn't touch: the events, facts, names and your voice. " +
            "Stay in character and never speak, act or decide for the user. Write only the new " +
            "version of that reply, with no notes, labels or commentary.)"

    /**
     * Text part added when a turn is a photo and nothing else. Some providers reject an image
     * with no text, and the picture still has to be read as something in the scene.
     */
    const val PHOTO_TURN =
        "(The user shows a photo and says nothing. It is in the scene. React only to what the picture actually shows.)"

    /**
     * Replaces a photo that is no longer attached. Later turns keep the words and this note
     * instead of sending every earlier picture again.
     */
    const val PHOTO_EARLIER =
        "(A photo was shown with this message. It is no longer attached.)"

    /**
     * The hidden user line for Continue, and for redoing a reply that follows the character's
     * own line: the transcript must not treat it as something the user said.
     */
    const val CONTINUE_USER_TURN =
        "Continue your last message from exactly where it stopped. Write only what comes next."

    /**
     * The hidden user turn for Continue: an optional scene note followed by [CONTINUE_DIRECTION].
     * Sent only at the tail of the request and never shown, so the system prompt (and the provider
     * cache keyed on it) stays exactly what the previous turn sent.
     */
    fun continueTurn(sceneNote: String? = null): String =
        listOfNotNull(sceneNote?.takeIf { it.isNotBlank() }, CONTINUE_DIRECTION)
            .joinToString("\n\n")

    /** Wraps a `_(Reminder:)_` so the model does not play it as the user's next line. */
    private const val SCENE_NOTE_BODY = "Scene note, not spoken aloud:\n"
    const val SCENE_NOTE_OPEN = "($SCENE_NOTE_BODY"
    private const val SCENE_NOTE_CLOSE = "\n)"

    /** Every bracket a model may echo the note in, each closing with its own pair. */
    private val sceneNoteForms = RpBrackets.pairs.map { (open, close) -> "$open$SCENE_NOTE_BODY" to "\n$close" }

    fun sceneNote(body: String): String = SCENE_NOTE_OPEN + body.trim() + SCENE_NOTE_CLOSE

    /** The note inside [sceneNote], or null when [text] has none. */
    fun sceneNoteBody(text: String): String? {
        val open = sceneNoteOpenAt(text, 0) ?: return null
        val from = open.index + open.length
        val close = text.indexOf(open.close, from)
        val body = if (close < 0) text.substring(from) else text.substring(from, close)
        return body.trim().ifBlank { null }
    }

    /**
     * A reply that opens by echoing the scene note, with the story after it. The note on its
     * own is left in place, so a reply that is only the echo is not wiped to nothing.
     * An echo in any of [RpBrackets] is stripped the same way.
     */
    fun withoutLeadingSceneNote(text: String): String {
        val trimmed = text.trim()
        val open = sceneNoteOpenAt(trimmed, 0) ?: return text
        if (open.index != 0) return text
        val from = open.length
        val end = trimmed.indexOf(open.close, from)
        if (end < 0) return text
        val rest = trimmed.substring(end + open.close.length).trim()
        return rest.ifEmpty { trimmed }
    }

    /**
     * True when [text] is only a scene note, in any bracket form [withoutLeadingSceneNote]
     * strips. The canonical ASCII wrapper is not the only echo models send.
     */
    fun isBareSceneNote(text: String): Boolean {
        val trimmed = text.trim()
        val open = sceneNoteOpenAt(trimmed, 0) ?: return false
        if (open.index != 0) return false
        val end = trimmed.indexOf(open.close, open.length)
        if (end < 0) return false
        return trimmed.substring(end + open.close.length).isBlank()
    }

    private data class SceneNoteOpen(val index: Int, val length: Int, val close: String)

    private fun sceneNoteOpenAt(text: String, from: Int): SceneNoteOpen? {
        var best: SceneNoteOpen? = null
        for ((open, close) in sceneNoteForms) {
            val i = text.indexOf(open, from)
            if (i < 0) continue
            if (best == null || i < best.index) {
                best = SceneNoteOpen(i, open.length, close)
            }
        }
        return best
    }

    /**
     * SillyTavern-style placeholders used by imported cards: {{char}}, {{bot}}, {{user}} and the
     * older <BOT>/<USER>. {{bot}} is the same slot as {{char}}; cards use either spelling.
     * Case-insensitive.
     */
    private val standInNames = listOf("Alex", "Jordan", "Riley", "Casey", "Morgan", "Quinn")
    private val randomUserMacro = Regex("""\{\{\s*random_user_(\d+)\s*\}\}""", RegexOption.IGNORE_CASE)
    private val charMacro = Regex("""\{\{\s*(?:char|bot)\s*\}\}|<BOT>""", RegexOption.IGNORE_CASE)
    private val userMacro = Regex("""\{\{\s*user\s*\}\}|<USER>""", RegexOption.IGNORE_CASE)

    /**
     * A name that is not [avoid] and not [alsoAvoid]. An example's sample speaker has to be
     * someone other than the person in this chat, and other than the character: the first
     * stand-in used to be the character whenever their name was the one left after the user
     * was skipped (you are Alex, the card is Jordan).
     */
    fun standInName(index: Int, avoid: String, alsoAvoid: String = ""): String {
        val pool = standInNames.filter {
            !it.equals(avoid, ignoreCase = true) &&
                (alsoAvoid.isBlank() || !it.equals(alsoAvoid, ignoreCase = true))
        }.ifEmpty { standInNames }
        val n = index.coerceAtLeast(1)
        return pool[(n - 1) % pool.size]
    }

    fun expandMacros(text: String, charName: String, userName: String): String {
        if (text.isEmpty()) return text
        // A lambda, not a replacement string: names may contain $ or \, and a string
        // replacement reads those as group references (and can throw).
        val withStandIns = randomUserMacro.replace(text) { match ->
            standInName(match.groupValues[1].toIntOrNull() ?: 1, userName, charName)
        }
        return withStandIns
            .replace(charMacro) { charName }
            .replace(userMacro) { userName }
    }

    /**
     * Like [expandMacros], but a blank name leaves its placeholder in place. Lore keys use this
     * so a missing persona does not turn `{{user}}` into an empty key.
     */
    fun expandKnownMacros(text: String, charName: String, userName: String): String {
        if (text.isEmpty() || (charName.isBlank() && userName.isBlank())) return text
        var out = text
        if (userName.isNotBlank()) {
            out = randomUserMacro.replace(out) { match ->
                standInName(match.groupValues[1].toIntOrNull() ?: 1, userName, charName)
            }
        }
        if (charName.isNotBlank()) {
            out = out.replace(charMacro) { charName }
        }
        if (userName.isNotBlank()) {
            out = out.replace(userMacro) { userName }
        }
        return out
    }

    /**
     * Sent just before the newest user turn of a long chat. The card sits at the very top, and
     * over many turns a model drifts from it toward its own voice; this is what it reads last.
     */
    fun styleReminder(charName: String, userName: String): String =
        "(Out-of-story reminder, not a message from $userName: you are $charName. Keep $charName's " +
            "voice, personality and speech style from the definition at the top. Never speak, act " +
            "or decide for $userName. Don't reuse openings or phrases from your earlier replies. " +
            "Never mention this reminder.)"

    /** The names the prompt and the lore scan both use when the card or the persona has none. */
    fun chatNames(charName: String?, userName: String?): Pair<String, String> =
        (charName?.takeIf { it.isNotBlank() } ?: "GradatiON") to
            (userName?.takeIf { it.isNotBlank() } ?: "the user")

    /**
     * Card text a lore scan keeps, short fields first. Speech style sits with the setting so a
     * key that only appears in how they talk still matches after the chat is long.
     */
    fun loreCardFields(character: RpCharacter): List<String> = listOf(
        character.scenario,
        character.personality,
        character.style,
        character.greeting,
        character.prompt,
        character.instruction,
    ).map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Example dialogs: {{user}} is a stand-in, not the person in this chat, and so is
     * {{random_user_N}}. Filling the stand-in in first used to make the random name avoid
     * that stand-in instead of the real one, so {{random_user_1}} came out as this user
     * whenever their name was the stand-in that got displaced (Alex and Jordan swap).
     * The same list is skipped for the character, so the sample is not spoken by them.
     */
    fun expandExampleMacros(text: String, charName: String, realUserName: String): String {
        if (text.isEmpty()) return text
        val standIn = standInName(1, realUserName, charName)
        val withRandom = randomUserMacro.replace(text) { match ->
            standInName(match.groupValues[1].toIntOrNull() ?: 1, realUserName, charName)
        }
        return expandMacros(withRandom, charName, standIn)
    }

    /** Result of folding leading assistant greeting turns into the system prompt on the wire. */
    data class FoldedGreeting(val messages: List<FlexibleMessage>, val foldedCount: Int)

    /**
     * Folds leading plain-text assistant turns (the opening greeting, plus any Continue bubbles
     * directly on it before the user's first turn) into the system prompt under `## Opening Scene`.
     * Keeps the wire order strictly `system -> user -> assistant` for models trained on user-first
     * chats, leaves the UI transcript untouched, and keeps the system prefix byte-identical across
     * turns for KV/prompt caching.
     */
    fun foldOpeningGreeting(
        messages: List<FlexibleMessage>,
        maxLeadingAssistantToFold: Int = Int.MAX_VALUE
    ): FoldedGreeting {
        if (messages.size < 2 || maxLeadingAssistantToFold <= 0) return FoldedGreeting(messages, 0)
        val firstNonSystem = messages.indexOfFirst { it.role != "system" }
        if (firstNonSystem <= 0) return FoldedGreeting(messages, 0)
        val sysIdx = firstNonSystem - 1
        val sysText = (messages[sysIdx].content as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return FoldedGreeting(messages, 0)
        var count = 0
        var combined = ""
        while (count < maxLeadingAssistantToFold && firstNonSystem + count < messages.size) {
            val msg = messages[firstNonSystem + count]
            if (msg.role != "assistant" || msg.toolCalls != null) break
            val text = (msg.content as? JsonPrimitive)?.takeIf { it.isString }?.content ?: break
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) combined = RpContinuation.join(combined, trimmed)
            count++
        }
        if (count == 0) return FoldedGreeting(messages, 0)
        val newSys = if (combined.isEmpty()) sysText else "$sysText\n\n## Opening Scene\n$combined"
        val out = ArrayList<FlexibleMessage>(messages.size - count)
        for (i in 0 until firstNonSystem) {
            out.add(if (i == sysIdx) messages[i].copy(content = JsonPrimitive(newSys)) else messages[i])
        }
        for (i in (firstNonSystem + count) until messages.size) {
            out.add(messages[i])
        }
        return FoldedGreeting(out, count)
    }

    /** Lean roleplay guidelines: no rigid turn template or bracket placeholders that models echo. */
    private fun roleplayFormat(showThoughts: Boolean) = buildString {
        append("## Guidelines\n")
        append("- Never speak, act, or decide for the user. Leave room for the user to respond.\n")
        append("- Write naturally in your character's voice; match reply length and pacing to the moment (dialogue, action, or silence as fits).\n")
        append("- Use *italics* for narration or actions and \"quotes\" for spoken dialogue")
        if (showThoughts) {
            append(", and (parentheses) for inner thoughts when appropriate.\n")
        } else {
            append(". Do not write inner thoughts in parentheses.\n")
        }
        append("- Move the scene forward without repeating earlier openings or gestures, and keep Memory and World Lore consistent.\n")
        append("- When a user message includes a photo, that photo is in the scene. React only to what it actually shows.")
    }

    fun buildSystemPrompt(
        character: RpCharacter?,
        persona: String,
        lore: String,
        instruction: String,
        thirdPerson: Boolean,
        showThoughts: Boolean,
        isLlm: Boolean,
        memory: String = "",
        facts: String = "",
        userName: String = "",
        definitionCap: Int? = null
    ): String {
        val char = character
        val who = userName.ifBlank { "the user" }
        val macro = { t: String -> expandMacros(t, char?.name?.ifBlank { null } ?: "GradatiON", who) }

        val parts = mutableListOf<String>()
        if (isLlm) {
            parts.add(
                "You are GradatiON, a candid, witty AI with an unfiltered edge. " +
                    "Match the user's energy, speak directly without lecturing or padding, and stay natural."
            )
        } else {
            val intro = if (char != null && char.name.isNotBlank()) {
                "You are ${char.name} in an ongoing fictional roleplay. Stay in character at all times and never act as an AI assistant."
            } else {
                "Stay in character in an ongoing fictional roleplay. Never act as an AI assistant."
            }
            parts.add(intro)
        }

        if (persona.isNotBlank()) {
            parts.add(
                "\nThe user" +
                    (if (userName.isNotBlank()) " is $userName." else ".") +
                    "\n${macro(persona)}"
            )
        }

        if (!isLlm && char != null) {
            val definition = buildString {
                if (char.prompt.isNotBlank()) {
                    append("\n${macro(char.prompt)}")
                } else {
                    if (char.personality.isNotBlank()) append("\nPersonality: ${macro(char.personality)}")
                    if (char.style.isNotBlank()) append("\nSpeech style: ${macro(char.style)}")
                    if (char.scenario.isNotBlank()) append("\nScenario: ${macro(char.scenario)}")
                    val examples = parseExamples(char.examplesJson)
                    if (examples.isNotEmpty()) {
                        val charName = char.name
                        val sampleUser = standInName(1, who, charName)
                        append("\nExample dialogs (other conversations, not this one):")
                        examples.forEach { ex ->
                            if (ex.user.isNotBlank() || ex.char.isNotBlank()) {
                                val say = { line: String -> expandExampleMacros(line, charName, who) }
                                if (ex.user.isNotBlank()) append("\n  $sampleUser: ${say(ex.user)}")
                                if (ex.char.isNotBlank()) append("\n  $charName: ${say(ex.char)}")
                            }
                        }
                    }
                }
            }
            // The start of the card stays. Examples and the tail go only after history no longer fits.
            val clipped = clipHead(definition, definitionCap)
            if (clipped.isNotBlank()) parts.add(clipped)
        }

        val loreText = prepareLore(lore)
        if (loreText.isNotBlank()) {
            parts.add("\nWorld Lore:\n${macro(loreText)}")
        }
        // Cut at a line break when one is near, so a fact is not left half-written.
        val memoryText = clipHead(memory.trim(), MEMORY_MAX_CHARS)
        if (memoryText.isNotBlank()) {
            // Written by the user. Auto-rewrite is not allowed to replace this.
            parts.add("\n## Memory (the user asked to keep this true)\n${macro(memoryText)}")
        }
        val factsText = clipHead(facts.trim(), MEMORY_MAX_CHARS)
        if (factsText.isNotBlank()) {
            parts.add("\n## Facts (from this story, including other people)\n${macro(factsText)}")
        }
        if (instruction.isNotBlank()) {
            parts.add("\nAdditional instruction: ${macro(instruction)}")
        }
        if (!isLlm && thirdPerson) {
            val ref = char?.name?.ifBlank { null } ?: "your character's name"
            parts.add(
                "\nWrite in third person using $ref or he/she/it instead of 'I'."
            )
        }
        if (!isLlm) {
            parts.add("\n${roleplayFormat(showThoughts)}")
        }
        return parts.joinToString("")
    }

    fun parseExamples(examplesJson: String): List<RpExampleDialog> {
        if (examplesJson.isBlank()) return emptyList()
        return try {
            json.decodeFromString<List<RpExampleDialog>>(examplesJson)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun formatExamplesForEdit(examplesJson: String): String {
        val examples = parseExamples(examplesJson)
        if (examples.isEmpty()) return ""
        return examples.joinToString("\n---\n") { ex ->
            "User: ${ex.user}\nChar: ${ex.char}"
        }
    }

    /**
     * Parse the character-edit freeform example text. Blocks are separated by `---` or by a
     * card's `<START>` line; a `<START>` between exchanges used to be kept as dialogue, so the
     * later exchange was saved as part of the first reply. The same line at the end of the
     * text, with no break after it, was still stored as the reply, and so was `END_OF_DIALOG`.
     * Labels are `User`/`Char`/`Bot`, the card macros `{{user}}`/`{{char}}`/`{{bot}}`, and the
     * older `<USER>`/`<BOT>` tags. `Bot:` is the character side; it used to be saved as the
     * user's line.
     * A blank line before the label, a Windows line break, a Unicode line break, spaces
     * around the dashes, a space before the colon, or a fullwidth colon still count.
     * `<END_OF_DIALOG>` is the same end marker as `END_OF_DIALOG`; the brackets used to
     * leave it in the reply and glue the next exchange on. The character may speak
     * first: that used to swallow the User line into the reply. A later line that only
     * looks like a label stays in the side that is already open, so a reply can quote one.
     */
    fun parseExamplesFromEdit(text: String): List<RpExampleDialog> {
        if (text.isBlank()) return emptyList()
        // U+2028 / U+2029 are line breaks. Leaving them meant a `<START>` on the next
        // line never split, and both exchanges were saved as one reply.
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            .replace('\u2028', '\n').replace('\u2029', '\n').replace('\u0085', '\n')
        val label = Regex(
            """(?i)^[ \t]*((?:\{\{\s*(?:user|char|bot)\s*\}\})|(?:<(?:user|bot)>)|user|char|bot)[ \t]*[:：][ \t]*(.*)$"""
        )
        // A marker that ends the text has no newline after it. Requiring one used to leave
        // that `<START>` or `END_OF_DIALOG` on the reply. `<END_OF_DIALOG>` is the same line.
        return normalized.split(Regex("""(?i)\n[ \t]*(?:---|<(?:start|end_of_dialog)>|end_of_dialog)[ \t]*(?:\n|$)""")).mapNotNull { block ->
            val user = StringBuilder()
            val char = StringBuilder()
            var side: StringBuilder? = null
            var seenUser = false
            var seenChar = false
            for (line in block.split('\n')) {
                val match = label.matchEntire(line)
                val kind = match?.groupValues?.get(1)?.let(::exampleLabelSide)
                val openingUser = kind == "user" && !seenUser
                val openingChar = kind == "char" && !seenChar
                if ((openingUser || openingChar) && match != null) {
                    if (openingUser) seenUser = true else seenChar = true
                    side = if (openingUser) user else char
                    side.append(match.groupValues[2])
                } else if (side != null) {
                    side.append('\n')
                    side.append(line)
                }
            }
            if (!seenUser && !seenChar) return@mapNotNull null
            val userText = user.toString().trim()
            val charText = char.toString().trim()
            if (userText.isEmpty() && charText.isEmpty()) null else RpExampleDialog(userText, charText)
        }
    }

    /** `{{bot}}`, `<BOT>`, and `Bot` are the character side. The token keeps whatever wrapping it had. */
    private fun exampleLabelSide(token: String): String {
        val bare = token.trim()
            .removePrefix("{{").removePrefix("<")
            .removeSuffix("}}").removeSuffix(">")
            .trim()
        return if (bare.equals("user", ignoreCase = true)) "user" else "char"
    }

    /** Keep the start of a long definition. Cut on a line break when one sits in the latter half. */
    fun clipHead(text: String, maxChars: Int?): String {
        if (maxChars == null || text.length <= maxChars) return text
        val cut = text.take(maxChars)
        val newline = cut.lastIndexOf('\n')
        return if (newline > maxChars / 2) cut.take(newline).trimEnd() else cut.trimEnd()
    }

    fun prepareLore(lore: String): String {
        if (lore.isBlank()) return ""
        return if (lore.length > LORE_MAX_CHARS) {
            lore.take(LORE_MAX_CHARS) + "\n…[lore truncated]"
        } else {
            lore
        }
    }

    fun combineInstruction(
        charInstruction: String,
        reminder: String?,
        messageInstruct: String?
    ): String {
        return buildList {
            if (charInstruction.isNotBlank()) add(charInstruction)
            if (!reminder.isNullOrBlank()) add(reminder)
            if (!messageInstruct.isNullOrBlank()) add(messageInstruct)
        }.joinToString("\n")
    }
}
