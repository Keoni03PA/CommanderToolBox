package com.keoniacco.commandertoolbox.utils

import com.keoniacco.commandertoolbox.models.CardEntity

enum class EntryStatus {
    VALID_COMMANDER,
    ILLEGAL_COMMANDER,
    ERROR_CARD
}

data class ParsedDeckEntry(
    val quantity: Int,
    val cardName: String,
    val matchedCard: CardEntity?,
    val status: EntryStatus,
    val statusMessage: String
)

data class SavedDeck(
    val id: String,
    val name: String,
    val powerLevel: Int,
    val bracket: Int,
    val entries: List<ParsedDeckEntry>
)

private val ignoredHeaderLines = setOf(
    "deck",
    "commander",
    "sideboard",
    "companion"
)

private val quantityLineRegex = Regex("""^(\d+)x?\s+(.+)$""", RegexOption.IGNORE_CASE)
private val multiSpaceRegex = Regex("""\s+""")

private fun normalizeCardKey(name: String): String {
    return name.trim().replace(multiSpaceRegex, " ").lowercase()
}

private fun findMatchingCard(
    rawCardName: String,
    exactMap: Map<String, CardEntity>,
    frontFaceMap: Map<String, CardEntity>
): CardEntity? {
    val normalized = normalizeCardKey(rawCardName)
    return exactMap[normalized] ?: frontFaceMap[normalized]
}

fun parseDecklistText(rawText: String, allCards: List<CardEntity>): List<ParsedDeckEntry> {
    val exactMap = allCards.associateBy { normalizeCardKey(it.name) }
    val frontFaceMap = buildMap {
        allCards.forEach { card ->
            val frontName = card.name.substringBefore(" // ").trim()
            if (frontName.isNotEmpty()) {
                putIfAbsent(normalizeCardKey(frontName), card)
            }
        }
    }

    val results = ArrayList<ParsedDeckEntry>()

    rawText.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty() ||
            line.startsWith("//") ||
            line.startsWith("#") ||
            normalizeCardKey(line) in ignoredHeaderLines
        ) {
            return@forEach
        }

        try {
            val withoutPrefix = line.replace(Regex("""^commander:\s*""", RegexOption.IGNORE_CASE), "")
            val match = quantityLineRegex.find(withoutPrefix)
            val quantity = match?.groupValues?.get(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val cardName = (match?.groupValues?.get(2) ?: withoutPrefix)
                .substringBefore(" (")
                .substringBefore(" [")
                .trim()
                .replace(multiSpaceRegex, " ")

            if (cardName.isEmpty()) {
                results.add(
                    ParsedDeckEntry(
                        quantity = quantity,
                        cardName = line,
                        matchedCard = null,
                        status = EntryStatus.ERROR_CARD,
                        statusMessage = "Carta errata: nome non valido"
                    )
                )
                return@forEach
            }

            val matched = findMatchingCard(cardName, exactMap, frontFaceMap)
            when {
                matched == null -> {
                    results.add(
                        ParsedDeckEntry(
                            quantity = quantity,
                            cardName = cardName,
                            matchedCard = null,
                            status = EntryStatus.ERROR_CARD,
                            statusMessage = "Carta errata: non trovata nel database"
                        )
                    )
                }

                matched.hasDataError -> {
                    results.add(
                        ParsedDeckEntry(
                            quantity = quantity,
                            cardName = cardName,
                            matchedCard = matched,
                            status = EntryStatus.ERROR_CARD,
                            statusMessage = "Carta errata: dati incompleti nel database"
                        )
                    )
                }

                !matched.isLegalCommander -> {
                    results.add(
                        ParsedDeckEntry(
                            quantity = quantity,
                            cardName = matched.name,
                            matchedCard = matched,
                            status = EntryStatus.ILLEGAL_COMMANDER,
                            statusMessage = "Carta non adatta: non legale in Commander"
                        )
                    )
                }

                else -> {
                    results.add(
                        ParsedDeckEntry(
                            quantity = quantity,
                            cardName = matched.name,
                            matchedCard = matched,
                            status = EntryStatus.VALID_COMMANDER,
                            statusMessage = "Valida in Commander"
                        )
                    )
                }
            }
        } catch (_: Exception) {
            results.add(
                ParsedDeckEntry(
                    quantity = 1,
                    cardName = line,
                    matchedCard = null,
                    status = EntryStatus.ERROR_CARD,
                    statusMessage = "Carta errata: errore durante l'analisi"
                )
            )
        }
    }

    return results
}

fun estimatePowerLevel(entries: List<ParsedDeckEntry>): Int {
    val totalCards = entries.sumOf { it.quantity }
    val validCards = entries
        .filter { it.status == EntryStatus.VALID_COMMANDER }
        .mapNotNull { it.matchedCard }
    val avgCmc = if (validCards.isNotEmpty()) {
        validCards.map { it.cmc }.average()
    } else {
        3.5
    }

    val curveScore = when {
        avgCmc <= 2.3 -> 4
        avgCmc <= 2.9 -> 3
        avgCmc <= 3.6 -> 2
        else -> 1
    }
    val deckSizeScore = when {
        totalCards >= 95 -> 2
        totalCards >= 60 -> 1
        else -> 0
    }
    return (4 + curveScore + deckSizeScore).coerceIn(1, 10)
}

fun estimateBracket(powerLevel: Int): Int {
    return when {
        powerLevel <= 4 -> 1
        powerLevel <= 6 -> 2
        powerLevel <= 8 -> 3
        else -> 4
    }
}
