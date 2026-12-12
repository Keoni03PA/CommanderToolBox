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
    val bracket: Int,
    val bracketReason: String,
    val powerLevel: Double,
    val powerLevelReason: String,
    val gameChangersCount: Int = 0,
    val combos: List<ComboMatch> = emptyList(),
    val spellbookEstimate: SpellbookBracketEstimate? = null,
    val sourceLabel: String = "Analisi Locale + Commander Spellbook"
) {
    fun summaryText(): String {
        val plFormatted = String.format(Locale.ITALIAN, "%.1f", powerLevel)
        return "Bracket $bracket • Power Level $plFormatted/10"
    }
}

private fun normalizeName(raw: String): String =
    raw.trim().lowercase(Locale.ROOT)

private fun hasMassLandDenialText(oracleText: String): Boolean {
    val text = oracleText.lowercase(Locale.ROOT)
    return text.contains("destroy all lands") ||
        text.contains("exile all lands") ||
        (text.contains("each player") && text.contains("lands") &&
            (text.contains("destroy") || text.contains("sacrifice") || text.contains("exile")))
}

private fun isExtraTurnCard(oracleText: String): Boolean {
    val text = oracleText.lowercase(Locale.ROOT)
    return text.contains("take an extra turn")
}

private fun parseBracketNumber(raw: Any?): Int? {
    if (raw == null || raw == JSONObject.NULL) return null
    return when (raw) {
        is Number -> raw.toInt().coerceIn(1, 5)
        is String -> {
            val cleaned = raw.trim().lowercase(Locale.ROOT)
            when {
                cleaned.contains("1") || cleaned.contains("exhibition") -> 1
                cleaned.contains("2") || cleaned.contains("core") -> 2
                cleaned.contains("3") || cleaned.contains("upgraded") -> 3
                cleaned.contains("4") || cleaned.contains("optimized") -> 4
                cleaned.contains("5") || cleaned.contains("cedh") -> 5
                else -> cleaned.toIntOrNull()?.coerceIn(1, 5)
            }
        }
        else -> null
    }
}

private fun collectComboTitlesFromSpellbookJson(obj: JSONObject): List<String> {
    val titles = mutableListOf<String>()
    val keys = listOf("combos", "included", "results", "variants")
    for (key in keys) {
        val arr: JSONArray? = obj.optJSONArray(key)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i)
                val name = item?.optString("name")?.trim()
                    ?: item?.optString("title")?.trim()
                    ?: arr.optString(i).trim()
                if (name.isNotBlank() && name != "null") {
                    titles.add(name)
                }
            }
        }
    }
    return titles.distinct()
}

suspend fun fetchSpellbookBracketEstimate(
    entries: List<ParsedDeckEntry>,
    commandNames: List<String> = emptyList()
): SpellbookBracketEstimate? = withContext(Dispatchers.IO) {
    val cardEntries = entries.filter { it.cardName.isNotBlank() }
    if (cardEntries.isEmpty() && commandNames.isEmpty()) return@withContext null

    var connection: HttpURLConnection? = null
    try {
        val mainArray = JSONArray()
        cardEntries.forEach { entry ->
            val obj = JSONObject()
            obj.put("card", entry.matchedCard?.name ?: entry.cardName)
            obj.put("quantity", entry.quantity.coerceAtLeast(1))
            mainArray.put(obj)
        }

        val commandersArray = JSONArray()
        commandNames.filter { it.isNotBlank() }.forEach { cmd ->
            val obj = JSONObject()
            obj.put("card", cmd.trim())
            obj.put("quantity", 1)
            commandersArray.put(obj)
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
            setRequestProperty("User-Agent", "CommanderToolbox/2.0.0")
        }

        connection.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(payload)
            writer.flush()
        }

        if (connection.responseCode !in 200..299) {
            return@withContext null
        }

        val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
        if (!body.startsWith("{")) return@withContext null

        val root = JSONObject(body)
        val bracketRaw = when {
            root.has("bracket") -> root.opt("bracket")
            root.has("estimatedBracket") -> root.opt("estimatedBracket")
            root.has("estimated_bracket") -> root.opt("estimated_bracket")
            else -> null
        }

        val parsedBracket = parseBracketNumber(bracketRaw)
        val rawLabel = root.optString("bracket_desc")
            .ifBlank { root.optString("label") }
            .ifBlank { bracketRaw?.toString().orEmpty() }
            .trim()
        val reason = root.optString("reason")
            .ifBlank { root.optString("explanation") }
            .ifBlank { root.optString("description") }
            .trim()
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

/**
 * Valuta Bracket (1..4) e Power Level (1.0..10.0) in modo indipendente.
 * Il Power Level non alza mai il Bracket e l'eventuale stima di Commander Spellbook
 * non sovrascrive mai il Power Level.
 */
fun evaluateDeck(
    entries: List<ParsedDeckEntry>,
    detectedCombos: List<CardCombo>,
    gameChangerCardNames: Set<String> = emptySet(),
    spellbookEstimate: SpellbookBracketEstimate? = null
): DeckEvaluation {
    val comboMatches = detectedCombos.map { combo ->
        ComboMatch(
            id = combo.id,
            title = combo.name.ifBlank { "${combo.card1} + ${combo.card2}" },
            cards = listOfNotNull(
                combo.card1.takeIf { it.isNotBlank() },
                combo.card2.takeIf { it.isNotBlank() }
            ),
            explanation = combo.explanation
        )
    }

    val matchedCards = entries.mapNotNull { it.matchedCard }
    val normalizedGameChangers = gameChangerCardNames.map(::normalizeName).toSet()

    val gameChangersCount = if (normalizedGameChangers.isEmpty()) {
        0
    } else {
        entries.count { entry ->
            val candidateName = entry.matchedCard?.name ?: entry.cardName
            normalizeName(candidateName) in normalizedGameChangers
        }
    }

    val hasMassLandDenial = matchedCards.any { hasMassLandDenialText(it.oracleText) }
    val extraTurnCount = matchedCards.count { isExtraTurnCard(it.oracleText) }
    val comboCount = comboMatches.size
    val spellbookSuggestedBracket = spellbookEstimate?.estimatedBracket?.coerceIn(1, 4)
    val illegalCount = entries.count { it.status == EntryStatus.ILLEGAL_COMMANDER }

    // --- 1. Calcolo BRACKET (1..4) secondo le regole di fascia ---
    val bracketReasons = mutableListOf<String>()
    val localBracket = when {
        gameChangersCount > 3 || hasMassLandDenial || extraTurnCount >= 2 || comboCount >= 2 -> {
            if (gameChangersCount > 3) bracketReasons.add("$gameChangersCount Game Changers (>3)")
            if (hasMassLandDenial) bracketReasons.add("effetto mass land denial")
            if (extraTurnCount >= 2) bracketReasons.add("$extraTurnCount carte turno extra")
            if (comboCount >= 2) bracketReasons.add("$comboCount combo rilevate")
            4
        }
        gameChangersCount in 1..3 || comboCount == 1 || extraTurnCount == 1 -> {
            if (gameChangersCount in 1..3) bracketReasons.add("$gameChangersCount Game Changer (max 3)")
            if (comboCount == 1) bracketReasons.add("1 combo rilevata")
            if (extraTurnCount == 1) bracketReasons.add("1 carta turno extra")
            3
        }
        else -> {
            bracketReasons.add("0 Game Changers, nessuna combo o land denial rilevata")
            if (entries.sumOf { it.quantity } <= 100 && entries.isNotEmpty()) 2 else 1
        }
    }

    val bracket = if (spellbookSuggestedBracket != null && spellbookSuggestedBracket > localBracket) {
        bracketReasons.add("Spellbook indica Bracket $spellbookSuggestedBracket")
        spellbookSuggestedBracket
    } else {
        localBracket
    }

    if (illegalCount > 0) {
        bracketReasons.add("$illegalCount carte non legali in Commander da verificare")
    }

    // --- 2. Calcolo indipendente POWER LEVEL (1.0..10.0) ---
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
        "CMC medio %.2f, combo: %d (calcolo indipendente dal Bracket).",
        avgCmc,
        comboCount
    )

    return DeckEvaluation(
        bracket = bracket,
        bracketReason = bracketReasons.joinToString(" • "),
        powerLevel = powerLevel,
        powerLevelReason = powerLevelReason,
        gameChangersCount = gameChangersCount,
        combos = comboMatches,
        spellbookEstimate = spellbookEstimate
    )
}
