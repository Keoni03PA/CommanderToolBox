package com.keoniacco.commandertoolbox.utils

import com.keoniacco.commandertoolbox.data.CardCombo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.round

private const val SPELLBOOK_ESTIMATE_BRACKET_URL =
    "https://backend.commanderspellbook.com/estimate-bracket"
private const val SPELLBOOK_USER_AGENT = "CommanderToolbox/2.0.0"

private val multiSpaceRegex = Regex("""\s+""")
private val spellbookComboArrayKeys = listOf("combos", "included", "results", "variants")
private val spellbookBracketKeys = listOf("bracket", "estimatedBracket", "estimated_bracket")
private val spellbookLabelKeys = listOf("bracket_desc", "label")
private val spellbookReasonKeys = listOf("reason", "explanation", "description")

data class ComboMatch(
    val id: String = "",
    val title: String = "",
    val cards: List<String> = emptyList(),
    val explanation: String = "",
    val externalUrl: String? = null
)

data class SpellbookBracketEstimate(
    val estimatedBracket: Int? = null,
    val rawLabel: String = "",
    val reason: String = "",
    val comboTitles: List<String> = emptyList()
)

data class DeckEvaluation(
    val localBracket: Int,
    val localBracketReason: String,
    val powerLevel: Double,
    val powerLevelReason: String,
    val gameChangersCount: Int = 0,
    val combos: List<ComboMatch> = emptyList(),
    val spellbookEstimate: SpellbookBracketEstimate? = null,
    val sourceLabel: String = "Valutazione Locale + Commander Spellbook"
) {
    fun summaryText(): String {
        val plFormatted = String.format(Locale.ITALIAN, "%.1f", powerLevel)
        val sbPart = spellbookEstimate?.estimatedBracket?.let { " • Spellbook B$it" }
            ?: spellbookEstimate?.rawLabel?.takeIf { it.isNotBlank() }?.let { " • Spellbook: $it" }
            ?: ""
        return "Locale B$localBracket$sbPart • Power Level $plFormatted/10"
    }
}

private fun ParsedDeckEntry.effectiveName(): String =
    matchedCard?.name?.trim()?.takeIf { it.isNotEmpty() } ?: cardName.trim()

private fun ParsedDeckEntry.safeQuantity(): Int =
    quantity.coerceAtLeast(1)

private fun normalizeName(raw: String): String =
    raw
        .replace("’", "'")
        .replace("‘", "'")
        .replace("`", "'")
        .replace("´", "'")
        .replace(multiSpaceRegex, " ")
        .trim()
        .lowercase(Locale.ROOT)

private fun JSONObject.firstNonBlank(vararg keys: String): String =
    keys.firstNotNullOfOrNull { key ->
        optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }.orEmpty()

private fun hasMassLandDenialText(oracleText: String): Boolean {
    val text = oracleText.lowercase(Locale.ROOT)
    return text.contains("destroy all lands") ||
        text.contains("exile all lands") ||
        (
            text.contains("each player") &&
                text.contains("lands") &&
                (text.contains("destroy") || text.contains("sacrifice") || text.contains("exile"))
            )
}

private fun isExtraTurnCard(oracleText: String): Boolean =
    oracleText.lowercase(Locale.ROOT).contains("take an extra turn")

private fun parseBracketNumber(raw: Any?): Int? {
    if (raw == null || raw == JSONObject.NULL) return null
    return when (raw) {
        is Number -> raw.toInt().coerceIn(1, 5)
        is String -> {
            val cleaned = raw.trim().lowercase(Locale.ROOT)
            cleaned.toIntOrNull()?.coerceIn(1, 5) ?: when {
                Regex("""\b1\b""").containsMatchIn(cleaned) || cleaned.contains("exhibition") -> 1
                Regex("""\b2\b""").containsMatchIn(cleaned) || cleaned.contains("core") -> 2
                Regex("""\b3\b""").containsMatchIn(cleaned) || cleaned.contains("upgraded") -> 3
                Regex("""\b4\b""").containsMatchIn(cleaned) || cleaned.contains("optimized") -> 4
                Regex("""\b5\b""").containsMatchIn(cleaned) || cleaned.contains("cedh") -> 5
                else -> null
            }
        }
        else -> null
    }
}

private fun collectComboTitlesFromSpellbookJson(obj: JSONObject): List<String> =
    spellbookComboArrayKeys.flatMap { key ->
        val arr: JSONArray? = obj.optJSONArray(key)
        if (arr == null) {
            emptyList()
        } else {
            (0 until arr.length()).mapNotNull { i ->
                val item = arr.optJSONObject(i)
                val name = item?.firstNonBlank("name", "title")
                    ?: arr.optString(i).trim()
                name.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            }
        }
    }.distinct()

suspend fun fetchSpellbookBracketEstimate(
    entries: List<ParsedDeckEntry>,
    commandNames: List<String> = emptyList()
): SpellbookBracketEstimate? = withContext(Dispatchers.IO) {
    val cardEntries = entries.filter { it.cardName.isNotBlank() }
    val cleanCommanders = commandNames.map { it.trim() }.filter { it.isNotEmpty() }
    if (cardEntries.isEmpty() && cleanCommanders.isEmpty()) return@withContext null

    var connection: HttpURLConnection? = null
    try {
        val mainArray = JSONArray().apply {
            cardEntries.forEach { entry ->
                put(
                    JSONObject().apply {
                        put("card", entry.effectiveName())
                        put("quantity", entry.safeQuantity())
                    }
                )
            }
        }

        val commandersArray = JSONArray().apply {
            cleanCommanders.forEach { cmd ->
                put(
                    JSONObject().apply {
                        put("card", cmd)
                        put("quantity", 1)
                    }
                )
            }
        }

        val payload = JSONObject().apply {
            put("main", mainArray)
            put("commanders", commandersArray)
        }.toString()

        connection = (URL(SPELLBOOK_ESTIMATE_BRACKET_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", SPELLBOOK_USER_AGENT)
        }

        connection.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(payload)
            writer.flush()
        }

        if (connection.responseCode !in 200..299) return@withContext null

        val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
        if (!body.startsWith("{")) return@withContext null

        val root = JSONObject(body)
        val bracketRaw = spellbookBracketKeys.firstNotNullOfOrNull { key ->
            if (root.has(key)) root.opt(key) else null
        }

        val parsedBracket = parseBracketNumber(bracketRaw)
        val rawLabel = root.firstNonBlank(*spellbookLabelKeys.toTypedArray())
            .ifEmpty { bracketRaw?.toString().orEmpty().trim() }
        val reason = root.firstNonBlank(*spellbookReasonKeys.toTypedArray())
        val comboTitles = collectComboTitlesFromSpellbookJson(root)

        if (parsedBracket == null && rawLabel.isBlank() && reason.isBlank() && comboTitles.isEmpty()) {
            return@withContext null
        }

        SpellbookBracketEstimate(
            estimatedBracket = parsedBracket,
            rawLabel = rawLabel,
            reason = reason,
            comboTitles = comboTitles
        )
    } catch (_: Exception) {
        null
    } finally {
        connection?.disconnect()
    }
}

private fun CardCombo.toMatch(): ComboMatch = ComboMatch(
    id = id,
    title = name.ifBlank { "$card1 + $card2" },
    cards = listOfNotNull(
        card1.trim().takeIf { it.isNotEmpty() },
        card2.trim().takeIf { it.isNotEmpty() }
    ),
    explanation = explanation
)

/**
 * Valuta Bracket Locale (1..4) e Power Level (1.0..10.0) in modo indipendente,
 * preservando la stima di Commander Spellbook come valutazione separata.
 */
fun evaluateDeck(
    entries: List<ParsedDeckEntry>,
    detectedCombos: List<CardCombo>,
    gameChangerCardNames: Set<String> = emptySet(),
    spellbookEstimate: SpellbookBracketEstimate? = null
): DeckEvaluation {
    val comboMatches = detectedCombos.map { it.toMatch() }
    val comboCount = comboMatches.size

    val matchedCards = entries.mapNotNull { it.matchedCard }
    val normalizedGameChangers = gameChangerCardNames
        .map(::normalizeName)
        .filter { it.isNotEmpty() }
        .toSet()

    val gameChangersCount = if (normalizedGameChangers.isEmpty()) {
        0
    } else {
        entries.sumOf { entry ->
            if (normalizeName(entry.effectiveName()) in normalizedGameChangers) {
                entry.safeQuantity()
            } else {
                0
            }
        }
    }

    val hasMassLandDenial = matchedCards.any { hasMassLandDenialText(it.oracleText) }
    val extraTurnCount = entries.sumOf { entry ->
        val oracle = entry.matchedCard?.oracleText.orEmpty()
        if (isExtraTurnCard(oracle)) entry.safeQuantity() else 0
    }
    val illegalCount = entries.count { it.status == EntryStatus.ILLEGAL_COMMANDER }
    val totalCards = entries.sumOf { it.safeQuantity() }

    // 1. Valutazione BRACKET LOCALE (1..4) — indipendente da Commander Spellbook
    val localBracketReasons = mutableListOf<String>()
    val localBracket = when {
        gameChangersCount > 3 || hasMassLandDenial || extraTurnCount >= 2 || comboCount >= 2 -> {
            if (gameChangersCount > 3) localBracketReasons.add("$gameChangersCount Game Changers (>3)")
            if (hasMassLandDenial) localBracketReasons.add("effetto mass land denial")
            if (extraTurnCount >= 2) localBracketReasons.add("$extraTurnCount carte turno extra")
            if (comboCount >= 2) localBracketReasons.add("$comboCount combo rilevate")
            4
        }
        gameChangersCount in 1..3 || comboCount == 1 || extraTurnCount == 1 -> {
            if (gameChangersCount in 1..3) localBracketReasons.add("$gameChangersCount Game Changer (max 3)")
            if (comboCount == 1) localBracketReasons.add("1 combo rilevata")
            if (extraTurnCount == 1) localBracketReasons.add("1 carta turno extra")
            3
        }
        else -> {
            localBracketReasons.add("0 Game Changers, nessuna combo o land denial rilevata")
            if (totalCards in 1..100) 2 else 1
        }
    }

    if (illegalCount > 0) {
        localBracketReasons.add("$illegalCount carte non legali in Commander da verificare")
    }

    // 2. Valutazione POWER LEVEL (1.0..10.0) — indipendente da Bracket e Commander Spellbook
    val avgCmc = if (matchedCards.isNotEmpty()) matchedCards.map { it.cmc }.average() else 3.5
    val curveScore = when {
        avgCmc <= 2.2 -> 3.0
        avgCmc <= 2.8 -> 2.3
        avgCmc <= 3.5 -> 1.6
        else -> 1.0
    }
    val comboScore = (comboCount * 1.1).coerceAtMost(3.5)
    val completenessScore = if (entries.isNotEmpty()) {
        val validRatio = entries.count { it.status == EntryStatus.VALID_COMMANDER }.toDouble() / entries.size.toDouble()
        (validRatio * 3.5).coerceAtLeast(1.0)
    } else {
        1.0
    }

    val powerLevel = (round(((curveScore + comboScore + completenessScore).coerceIn(1.0, 10.0)) * 10.0) / 10.0)
    val powerLevelReason = String.format(
        Locale.ITALIAN,
        "CMC medio %.2f, combo: %d (calcolo indipendente).",
        avgCmc,
        comboCount
    )

    return DeckEvaluation(
        localBracket = localBracket,
        localBracketReason = localBracketReasons.joinToString(" • "),
        powerLevel = powerLevel,
        powerLevelReason = powerLevelReason,
        gameChangersCount = gameChangersCount,
        combos = comboMatches,
        spellbookEstimate = spellbookEstimate
    )
}
