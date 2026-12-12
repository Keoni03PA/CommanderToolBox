package com.keoniacco.commandertoolbox.utils

import com.keoniacco.commandertoolbox.models.CardEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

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
    val entries: List<ParsedDeckEntry>
)

fun interface ScryfallAlternativeResolver {
    suspend fun resolveAlternativeCard(rawCardName: String): CardEntity?
}

val defaultGameChangerCardNames: Set<String> = setOf(
    "ancient tomb",
    "chrome mox",
    "cyclonic rift",
    "demonic tutor",
    "drannith magistrate",
    "fierce guardianship",
    "force of will",
    "gaea's cradle",
    "grim monolith",
    "jeska's will",
    "mana drain",
    "mox diamond",
    "rhystic study",
    "smothering tithe",
    "the one ring",
    "vampiric tutor"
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
    return name
        .replace("’", "'")
        .replace("‘", "'")
        .replace("`", "'")
        .replace("´", "'")
        .trim()
        .replace(multiSpaceRegex, " ")
        .lowercase(Locale.ROOT)
}

fun isGameChangerCardName(
    rawName: String,
    gameChangerNames: Set<String> = defaultGameChangerCardNames
): Boolean {
    if (rawName.isBlank() || gameChangerNames.isEmpty()) return false
    val normalizedPool = gameChangerNames
        .map(::normalizeCardKey)
        .filter { it.isNotEmpty() }
        .toSet()
    return buildCandidateLookupNames(rawName).any { candidate ->
        normalizeCardKey(candidate) in normalizedPool
    }
}

fun findGameChangersInEntries(
    entries: List<ParsedDeckEntry>,
    gameChangerNames: Set<String> = defaultGameChangerCardNames
): List<ParsedDeckEntry> {
    return entries.filter { entry ->
        val matchedName = entry.matchedCard?.name.orEmpty()
        isGameChangerCardName(entry.cardName, gameChangerNames) ||
            (matchedName.isNotBlank() && isGameChangerCardName(matchedName, gameChangerNames))
    }
}

private fun buildCandidateLookupNames(rawCardName: String): List<String> {
    val clean = rawCardName.trim().replace(multiSpaceRegex, " ")
    if (clean.isEmpty()) return emptyList()

    val candidates = LinkedHashSet<String>(6)
    candidates.add(clean)

    val frontDoubleSlash = clean.substringBefore(" // ").trim()
    if (frontDoubleSlash.isNotEmpty()) candidates.add(frontDoubleSlash)

    val frontSingleSlash = clean.substringBefore("/").trim()
    if (frontSingleSlash.isNotEmpty()) candidates.add(frontSingleSlash)

    val straightApostrophe = clean
        .replace("’", "'")
        .replace("‘", "'")
        .replace("`", "'")
        .replace("´", "'")
    candidates.add(straightApostrophe)

    val straightFront = straightApostrophe.substringBefore(" // ").substringBefore("/").trim()
    if (straightFront.isNotEmpty()) candidates.add(straightFront)

    return candidates.toList()
}

private fun findMatchingCard(
    rawCardName: String,
    exactMap: Map<String, CardEntity>,
    frontFaceMap: Map<String, CardEntity>
): CardEntity? {
    for (candidate in buildCandidateLookupNames(rawCardName)) {
        val key = normalizeCardKey(candidate)
        val direct = exactMap[key] ?: frontFaceMap[key]
        if (direct != null) return direct
    }
    return null
}

private fun classifyMatchedCard(
    quantity: Int,
    requestedName: String,
    matched: CardEntity,
    resolvedFromAlternative: Boolean = false
): ParsedDeckEntry {
    if (matched.hasDataError) {
        return ParsedDeckEntry(
            quantity = quantity,
            cardName = requestedName,
            matchedCard = matched,
            status = EntryStatus.ERROR_CARD,
            statusMessage = "Carta errata: dati incompleti nel database"
        )
    }

    val suffix = if (resolvedFromAlternative && !requestedName.equals(matched.name, ignoreCase = true)) {
        " (nome alternativo -> ${matched.name})"
    } else {
        ""
    }

    return if (!matched.isLegalCommander) {
        ParsedDeckEntry(
            quantity = quantity,
            cardName = matched.name,
            matchedCard = matched,
            status = EntryStatus.ILLEGAL_COMMANDER,
            statusMessage = "Carta non adatta: non legale in Commander$suffix"
        )
    } else {
        ParsedDeckEntry(
            quantity = quantity,
            cardName = matched.name,
            matchedCard = matched,
            status = EntryStatus.VALID_COMMANDER,
            statusMessage = if (resolvedFromAlternative) {
                "Valida in Commander$suffix"
            } else {
                "Valida in Commander"
            }
        )
    }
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
            if (matched == null) {
                results.add(
                    ParsedDeckEntry(
                        quantity = quantity,
                        cardName = cardName,
                        matchedCard = null,
                        status = EntryStatus.ERROR_CARD,
                        statusMessage = "Carta errata: non trovata nel database"
                    )
                )
            } else {
                results.add(
                    classifyMatchedCard(
                        quantity = quantity,
                        requestedName = cardName,
                        matched = matched,
                        resolvedFromAlternative = false
                    )
                )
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

suspend fun resolveEntriesWithScryfallAlternatives(
    entries: List<ParsedDeckEntry>,
    allCards: List<CardEntity>,
    resolver: ScryfallAlternativeResolver? = null
): List<ParsedDeckEntry> = withContext(Dispatchers.IO) {
    if (entries.isEmpty()) return@withContext entries

    val exactMap = allCards.associateBy { normalizeCardKey(it.name) }
    val frontFaceMap = buildMap {
        allCards.forEach { card ->
            val frontName = card.name.substringBefore(" // ").trim()
            if (frontName.isNotEmpty()) {
                putIfAbsent(normalizeCardKey(frontName), card)
            }
        }
    }

    val cache = HashMap<String, CardEntity?>()

    entries.map { entry ->
        if (entry.status != EntryStatus.ERROR_CARD || entry.matchedCard != null) {
            return@map entry
        }

        val cacheKey = normalizeCardKey(entry.cardName)
        val resolvedCard = if (cache.containsKey(cacheKey)) {
            cache[cacheKey]
        } else {
            var found: CardEntity? = null
            for (candidate in buildCandidateLookupNames(entry.cardName)) {
                val remoteCandidate = if (resolver != null) {
                    resolver.resolveAlternativeCard(candidate)
                } else {
                    fetchScryfallAlternativeCard(candidate)
                }
                if (remoteCandidate != null) {
                    found = findMatchingCard(remoteCandidate.name, exactMap, frontFaceMap) ?: remoteCandidate
                    break
                }
            }
            cache[cacheKey] = found
            found
        }

        if (resolvedCard != null) {
            classifyMatchedCard(
                quantity = entry.quantity,
                requestedName = entry.cardName,
                matched = resolvedCard,
                resolvedFromAlternative = true
            )
        } else {
            entry
        }
    }
}

suspend fun fetchScryfallAlternativeCard(rawCardName: String): CardEntity? =
    withContext(Dispatchers.IO) {
        val clean = rawCardName.trim().replace(multiSpaceRegex, " ")
        if (clean.length < 2) return@withContext null

        val userAgent = "CommanderToolbox/2.0.0"
        val variants = buildCandidateLookupNames(clean)

        for (variant in variants) {
            val encoded = URLEncoder.encode(variant, "UTF-8")
            val endpoints = listOf(
                "https://api.scryfall.com/cards/named?fuzzy=$encoded",
                "https://api.scryfall.com/cards/search?q=${URLEncoder.encode(variant, "UTF-8")}&include_extras=true"
            )

            for (endpoint in endpoints) {
                val parsed = fetchCardEntityFromScryfallUrl(endpoint, userAgent, variant)
                if (parsed != null) return@withContext parsed
            }
        }

        null
    }

private fun fetchCardEntityFromScryfallUrl(
    endpoint: String,
    userAgent: String,
    fallbackKey: String
): CardEntity? {
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
        }

        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            return null
        }

        val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
        if (!body.startsWith("{")) return null

        val root = JSONObject(body)
        val cardObj = when (root.optString("object")) {
            "card" -> root
            "list" -> pickBestScryfallMatch(root, fallbackKey)
            else -> root.optJSONObject("card") ?: root
        } ?: return null

        mapScryfallJsonToCardEntity(cardObj, fallbackKey.hashCode())
    } catch (_: Exception) {
        null
    } finally {
        connection?.disconnect()
    }
}

private fun pickBestScryfallMatch(listObj: JSONObject, queryName: String): JSONObject? {
    val data = listObj.optJSONArray("data") ?: return null
    if (data.length() == 0) return null

    val targetKey = normalizeCardKey(queryName)
    for (i in 0 until data.length()) {
        val item = data.optJSONObject(i) ?: continue
        val namesToCheck = mutableListOf(
            item.optString("name"),
            item.optString("printed_name"),
            item.optString("flavor_name")
        )
        val faces = item.optJSONArray("card_faces")
        if (faces != null) {
            for (f in 0 until faces.length()) {
                val face = faces.optJSONObject(f) ?: continue
                namesToCheck.add(face.optString("name"))
                namesToCheck.add(face.optString("printed_name"))
                namesToCheck.add(face.optString("flavor_name"))
            }
        }
        if (namesToCheck.any { it.isNotBlank() && normalizeCardKey(it) == targetKey }) {
            return item
        }
    }

    return data.optJSONObject(0)
}

private fun mapScryfallJsonToCardEntity(obj: JSONObject, fallbackIndex: Int): CardEntity? {
    val name = obj.optString("name").trim()
    if (name.isEmpty()) return null

    val id = obj.optString("id").trim().ifEmpty { "${normalizeCardKey(name)}_$fallbackIndex" }
    val typeLine = obj.optString("type_line").trim()
    var oracleText = obj.optString("oracle_text").trim()
    val cmc = obj.optDouble("cmc", 0.0).let { if (it.isNaN() || it.isInfinite()) 0.0 else it }

    var imageUrl = obj.optJSONObject("image_uris")?.let { uris ->
        uris.optString("normal").ifEmpty {
            uris.optString("large").ifEmpty { uris.optString("border_crop") }
        }
    }.orEmpty()

    val faces = obj.optJSONArray("card_faces")
    if (faces != null && faces.length() > 0) {
        val faceTexts = mutableListOf<String>()
        for (i in 0 until faces.length()) {
            val face = faces.optJSONObject(i) ?: continue
            val fText = face.optString("oracle_text").trim()
            if (fText.isNotEmpty()) faceTexts.add(fText)
            if (i == 0 && imageUrl.isEmpty()) {
                imageUrl = face.optJSONObject("image_uris")?.let { uris ->
                    uris.optString("normal").ifEmpty {
                        uris.optString("large").ifEmpty { uris.optString("border_crop") }
                    }
                }.orEmpty()
            }
        }
        if (oracleText.isEmpty() && faceTexts.isNotEmpty()) {
            oracleText = faceTexts.joinToString("\n//\n")
        }
    }

    val commanderStatus = obj.optJSONObject("legalities")?.optString("commander")?.lowercase(Locale.ROOT).orEmpty()
    val legalCommander = commanderStatus == "legal" || commanderStatus == "restricted"

    val prices = obj.optJSONObject("prices")
    val priceEur = sanitizeScryfallPrice(prices?.optString("eur").orEmpty())
    val priceEurFoil = sanitizeScryfallPrice(prices?.optString("eur_foil").orEmpty())
    val priceUsd = sanitizeScryfallPrice(prices?.optString("usd").orEmpty())
    val priceUsdFoil = sanitizeScryfallPrice(prices?.optString("usd_foil").orEmpty())

    return CardEntity(
        id = id,
        name = name,
        typeLine = typeLine,
        oracleText = oracleText,
        imageUrl = imageUrl,
        cmc = cmc,
        isLegalCommander = legalCommander,
        hasDataError = false,
        priceEur = priceEur,
        priceEurFoil = priceEurFoil,
        priceUsd = priceUsd,
        priceUsdFoil = priceUsdFoil
    )
}

private fun sanitizeScryfallPrice(raw: String): String {
    val clean = raw.trim()
    return if (clean.isEmpty() || clean.equals("null", ignoreCase = true)) {
        "N/D"
    } else {
        clean
    }
}
