package io.github.stardomains3.oxproxion

import kotlinx.serialization.json.Json

/** One row of the Roleplay characters list: a character and the chat you would pick up with them. */
data class RpChatSummary(
    /** The chat the row opens: the newest one with this character. Null until you have talked. */
    val sessionId: Long?,
    val character: RpCharacter?,
    val name: String,
    val preview: String,
    /** When the newest chat was last touched; 0 for a character you have not talked to yet. */
    val timestamp: Long,
    /** How many chats there are with this character. */
    val chats: Int,
    val isLlm: Boolean
)

object RpChatSummaries {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Every character, one row each. Ones you are mid-story with come first, newest chat on top;
     * the rest follow by name, so the list is also where a new story starts. A character with
     * several chats shows the newest and counts the rest; plain-LLM chats share one row, and
     * chats whose character was deleted keep a row under the chat's own title so they aren't lost.
     */
    fun build(
        sessions: List<ChatSession>,
        characters: List<RpCharacter>,
        previews: Map<Long, String>,
        llmName: String,
        noPreview: String,
        startPrompt: String = noPreview,
        userName: String = "",
        /** What each character calls you; personas are per character. */
        userNameFor: (RpCharacter) -> String = { userName },
    ): List<RpChatSummary> {
        val byId = characters.associateBy { it.id }
        val groups = sessions
            .filter { it.chatMode() == ChatMode.RP }
            .groupBy { if (it.isLlm) LLM_KEY else it.characterId ?: ORPHAN_KEY - it.id }
        val talked = groups.values
            .map { group ->
                val newest = group.maxBy { it.timestamp }
                val character = if (newest.isLlm) null else newest.characterId?.let { byId[it] }
                RpChatSummary(
                    sessionId = newest.id,
                    character = character,
                    name = when {
                        newest.isLlm -> llmName
                        character != null -> character.name
                        else -> newest.title
                    },
                    preview = previews[newest.id].orEmpty().ifBlank { noPreview },
                    timestamp = newest.timestamp,
                    chats = group.size,
                    isLlm = newest.isLlm
                )
            }
            .sortedByDescending { it.timestamp }
        val met = talked.mapNotNull { it.character?.id }.toSet()
        val fresh = characters
            .filter { it.id !in met }
            .sortedBy { it.name.lowercase() }
            .map { c ->
                RpChatSummary(
                    sessionId = null,
                    character = c,
                    name = c.name,
                    preview = tagline(c, userNameFor(c)).ifBlank { startPrompt },
                    timestamp = 0L,
                    chats = 0,
                    isLlm = false
                )
            }
        return talked + fresh
    }

    /**
     * The first line of what the card says about itself, for a character you have not talked to.
     * {{char}} and {{user}} are the names, so the list does not show the placeholders.
     */
    fun tagline(c: RpCharacter, userName: String = ""): String {
        val who = c.name.ifBlank { "GradatiON" }
        val you = userName.ifBlank { "you" }
        // A divider or a line of marks is not the description. Folding stars used to leave
        // the row blank; a rule of dashes or equals stayed, and hid the sentence under it.
        val raw = listOf(c.personality, c.scenario, c.greeting)
            .firstNotNullOfOrNull { text ->
                // Decode once, then split, so a second pass cannot turn `&amp;amp;` into `&`.
                breakLines(decodeEntities(text)).lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { line -> foldMarks(RpPromptEngine.expandMacros(line, who, you)) }
                    .firstOrNull { it.isNotEmpty() && !isRuleLine(it) }
            }
            .orEmpty()
        return clipTagline(raw)
    }

    /**
     * [String.take] counts UTF-16 units. A limit that landed on the first half of an
     * emoji left a broken character at the end of the hub line.
     */
    private fun clipTagline(text: String): String {
        if (text.length <= TAGLINE_LIMIT) return text
        var end = TAGLINE_LIMIT
        if (text[end - 1].isHighSurrogate()) end--
        return text.substring(0, end).trimEnd()
    }

    /**
     * A pasted card breaks lines with `<br>` or a Unicode line separator, not only `\n`.
     * Leaving those in made the hub and the list show the next sentence, or the tag itself.
     */
    private fun breakLines(text: String): String =
        UNICODE_LINE.replace(BR.replace(text, "\n"), "\n")

    /** A horizontal rule, or a line that is only heading marks. Not a sentence. */
    private fun isRuleLine(line: String): Boolean {
        var marks = 0
        for (ch in line) {
            if (ch == ' ' || ch == '\t') continue
            if (ch != '#' && ch != '=' && ch != '-' && ch != '*' && ch != '_' && ch != '~' && ch != '`') return false
            marks++
        }
        return marks > 0
    }

    /**
     * The Lore tile lights only when a book would actually be used. A pin that was deleted
     * still counts when the active book is the fallback.
     */
    fun loreTileOn(loreEnabled: Boolean, pinnedBookExists: Boolean, activeBookExists: Boolean): Boolean =
        loreEnabled && (pinnedBookExists || activeBookExists)

    /**
     * A stored message as one line of plain text: markdown marks and line breaks folded away.
     * An underscore inside a word stays, so `snake_case` is still that word.
     */
    fun previewOf(storedContent: String): String {
        val element = parsed(storedContent)
        val text = if (element != null) MessageContent.text(element) else storedContent
        return foldMarkdown(text)
    }

    /**
     * The line under a character-list or character-History row.
     * A photo with no caption is [photoLabel], not an empty line that reads as no messages.
     * "You:" applies to words the user wrote, not to that photo label.
     */
    fun rowLine(role: String?, storedContent: String, youLabel: (String) -> String, photoLabel: String): String {
        val text = previewOf(storedContent)
        if (text.isNotBlank()) return if (role == "user") youLabel(text) else text
        val element = parsed(storedContent) ?: return ""
        return if (photoLabel.isNotBlank() && MessageContent.hasImage(element)) photoLabel else ""
    }

    /**
     * The same folding as [previewOf], for text already extracted from a stored message.
     * A truncated prefix (the RP list reads only 480 chars) comes back through History's
     * prefix-safe reader, whose fold has no entity or `<br>` handling; running it through
     * here keeps one-line previews reading the same either way.
     */
    fun foldLine(text: String): String = foldMarkdown(text)

    private fun parsed(storedContent: String) =
        try {
            json.parseToJsonElement(storedContent)
        } catch (_: Exception) {
            null
        }

    /**
     * Markdown marks come off. An underscore, hash, tilde, angle, star or backtick that is
     * part of the words stays: stripping every `_` turned `snake_case` into `snakecase`,
     * and stripping every `#` `~` `>` `*` or `` ` `` turned `C#`, `~/Downloads`, `2 * 3`
     * and a lone backtick into a different line. A letter is not only ASCII, so
     * `déjà_vu` keeps its underscore too. A heading, a blockquote, strikethrough,
     * emphasis, a list star and a closed code span still come off. A pasted `&amp;`
     * or `&#39;` is the character, not the entity.
     */
    private fun foldMarkdown(text: String): String =
        foldMarks(breakLines(decodeEntities(text)))

    private fun foldMarks(text: String): String =
        WHITESPACE.replace(
            stripBackticks(
                MD_EDGE_UNDERSCORE.replace(
                    stripStars(
                        MD_STRIKE.replace(
                            MD_QUOTE.replace(MD_HEADING.replace(text, ""), ""),
                            "",
                        ),
                    ),
                    "",
                ),
            ),
            " ",
        ).trim()

    /** Emphasis and a leading list star. A star in `2 * 3` or `a*b` is the word. */
    private fun stripStars(text: String): String {
        var cur = MD_LIST_STAR.replace(text, "")
        repeat(4) {
            val next = MD_STAR_EMPH.replace(cur) { it.groupValues[1] }
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    /** A closed code span. One backtick with nothing to close it is not a mark. */
    private fun stripBackticks(text: String): String =
        MD_BACKTICK_SPAN.replace(text) { it.groupValues[2] }

    /**
     * One HTML decode. Card text pasted from a page uses `&amp;` and `&#39;`, and the
     * hub was showing those tokens. `&amp;amp;` stays `&amp;` so a second pass is not taken.
     */
    private fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        return ENTITY.replace(text) { match ->
            val body = match.groupValues[1]
            val code = when {
                body.equals("amp", ignoreCase = true) -> return@replace "&"
                body.equals("lt", ignoreCase = true) -> return@replace "<"
                body.equals("gt", ignoreCase = true) -> return@replace ">"
                body.equals("quot", ignoreCase = true) -> return@replace "\""
                body.equals("apos", ignoreCase = true) -> return@replace "'"
                body.equals("nbsp", ignoreCase = true) -> return@replace " "
                body.startsWith("#x", ignoreCase = true) -> body.substring(2).toIntOrNull(16)
                body.startsWith("#") -> body.substring(1).toIntOrNull()
                else -> null
            }
            if (code == null || code !in 1..0x10FFFF || code in 0xD800..0xDFFF) match.value
            else String(Character.toChars(code))
        }
    }

    private val MD_HEADING = Regex("(?m)^#{1,6}[ \\t]+")
    private val MD_QUOTE = Regex("(?m)^>+[ \\t]*")
    private val MD_STRIKE = Regex("~~")
    private val MD_LIST_STAR = Regex("(?m)^\\*[ \\t]+")
    private val MD_STAR_EMPH = Regex("\\*{1,3}(?!\\s)([^*]+)(?<!\\s)\\*{1,3}")
    private val MD_BACKTICK_SPAN = Regex("(`+)([^`]+)\\1")
    private val MD_EDGE_UNDERSCORE = Regex("(?<![\\p{L}\\p{N}])_|_(?![\\p{L}\\p{N}])")
    private val WHITESPACE = Regex("\\s+")
    private val BR = Regex("(?i)<br\\b[^>]*>")
    private val UNICODE_LINE = Regex("[\u2028\u2029\u0085]")
    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    private const val TAGLINE_LIMIT = 140
    private const val LLM_KEY = -1L
    private const val ORPHAN_KEY = -1000L
}
