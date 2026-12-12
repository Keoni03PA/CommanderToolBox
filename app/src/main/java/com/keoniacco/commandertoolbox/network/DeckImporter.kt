package com.keoniacco.commandertoolbox.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class ImportedDeckData(
    val deckName: String?,
    val decklistText: String
)

interface DeckImporter {
    val sourceName: String
    fun canHandle(urlOrId: String): Boolean
    suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData>
}

private object WorkerDeckProxyClient {
    const val DEFAULT_WORKER_PROXY_URL = "https://commander-toolbox-decks.palumbo-g-manuel.workers.dev"
    private const val USER_AGENT = "CommanderToolbox/2.0"

    fun fetchFromWorker(
        proxyBaseUrl: String,
        provider: String,
        deckIdentifier: String
    ): Result<ImportedDeckData> {
        val cleanBase = proxyBaseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) {
            return Result.failure(IllegalStateException("URL proxy Worker non configurato"))
        }

        var connection: HttpURLConnection? = null
        return try {
            val encodedProvider = URLEncoder.encode(provider, "UTF-8")
            val encodedDeck = URLEncoder.encode(deckIdentifier.trim(), "UTF-8")
            val endpoint = "$cleanBase?provider=$encodedProvider&deck=$encodedDeck"

            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }

            val code = connection.responseCode
            val body = try {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Exception) {
                connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }

            if (code != HttpURLConnection.HTTP_OK) {
                val serverError = extractWorkerError(body)
                return Result.failure(
                    IllegalStateException(serverError ?: "HTTP $code dal proxy Worker")
                )
            }

            if (body.isBlank()) {
                return Result.failure(IllegalStateException("Risposta vuota dal Worker"))
            }

            val trimmed = body.trim()
            if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                val deckName = obj.optString("deckName")
                    .ifBlank { obj.optString("name") }
                    .takeIf { it.isNotBlank() }
                val decklistText = obj.optString("decklistText")
                    .ifBlank { obj.optString("decklist") }
                    .trim()

                if (decklistText.isEmpty()) {
                    return Result.failure(IllegalStateException("Decklist vuota restituita dal Worker"))
                }

                Result.success(
                    ImportedDeckData(
                        deckName = deckName,
                        decklistText = decklistText
                    )
                )
            } else {
                Result.success(
                    ImportedDeckData(
                        deckName = deckIdentifier.trim().takeIf { it.isNotBlank() },
                        decklistText = trimmed
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractWorkerError(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        return try {
            val obj = JSONObject(rawBody.trim())
            obj.optString("error")
                .ifBlank { obj.optString("message") }
                .takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}

class MoxfieldDeckImporter(
    private val proxyBaseUrl: String = WorkerDeckProxyClient.DEFAULT_WORKER_PROXY_URL
) : DeckImporter {
    override val sourceName: String = "Moxfield"

    override fun canHandle(urlOrId: String): Boolean {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.contains("moxfield.com/decks/", ignoreCase = true)) return true
        return extractDeckId(trimmed) != null
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> =
        withContext(Dispatchers.IO) {
            val deckId = extractDeckId(urlOrId)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Link o ID Moxfield non valido")
                )

            val directEndpoints = listOf(
                "https://api2.moxfield.com/v3/decks/all/$deckId",
                "https://api.moxfield.com/v3/decks/all/$deckId"
            )

            var lastError: Throwable = IllegalStateException("Impossibile contattare Moxfield")

            for (apiUrl in directEndpoints) {
                val directResult = fetchFromDirectUrl(apiUrl)
                if (directResult.isSuccess) {
                    val parsed = parseMoxfieldDeckJson(directResult.getOrThrow())
                    if (parsed.isSuccess) return@withContext parsed
                    lastError = parsed.exceptionOrNull() ?: lastError
                } else {
                    lastError = directResult.exceptionOrNull() ?: lastError
                }
            }

            if (proxyBaseUrl.isNotBlank()) {
                val proxyResult = WorkerDeckProxyClient.fetchFromWorker(
                    proxyBaseUrl = proxyBaseUrl,
                    provider = "moxfield",
                    deckIdentifier = deckId
                )
                if (proxyResult.isSuccess) return@withContext proxyResult
                lastError = proxyResult.exceptionOrNull() ?: lastError
            }

            Result.failure(lastError)
        }

    private fun fetchFromDirectUrl(apiUrl: String): Result<String> {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                )
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9,it;q=0.8")
                setRequestProperty("Referer", "https://moxfield.com/")
                setRequestProperty("Origin", "https://moxfield.com")
            }

            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return Result.failure(IllegalStateException("HTTP $code da Moxfield"))
            }
            Result.success(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseMoxfieldDeckJson(rawJson: String): Result<ImportedDeckData> {
        val root = JSONObject(rawJson)
        val deckName = root.optString("name").takeIf { it.isNotBlank() }
        val quantitiesByCard = LinkedHashMap<String, Int>()

        fun appendBoard(boardObj: JSONObject?) {
            if (boardObj == null) return
            val keys = boardObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entryObj = boardObj.optJSONObject(key) ?: continue
                val qty = entryObj.optInt("quantity", 1).coerceAtLeast(1)
                val cardObj = entryObj.optJSONObject("card")
                val cardName = cardObj?.optString("name")?.takeIf { it.isNotBlank() }
                    ?: entryObj.optString("cardName").takeIf { it.isNotBlank() }
                if (!cardName.isNullOrBlank()) {
                    val cleanName = cardName.trim()
                    quantitiesByCard[cleanName] = (quantitiesByCard[cleanName] ?: 0) + qty
                }
            }
        }

        val boardsObj = root.optJSONObject("boards")
        if (boardsObj != null) {
            appendBoard(boardsObj.optJSONObject("commanders"))
            appendBoard(boardsObj.optJSONObject("companions"))
            appendBoard(boardsObj.optJSONObject("mainboard"))
        } else {
            appendBoard(root.optJSONObject("commanders"))
            appendBoard(root.optJSONObject("companions"))
            appendBoard(root.optJSONObject("mainboard"))
        }

        val lines = quantitiesByCard.map { (name, qty) -> "$qty$name" }
        if (lines.isEmpty()) {
            return Result.failure(IllegalStateException("Nessuna carta trovata nel deck Moxfield"))
        }

        return Result.success(
            ImportedDeckData(
                deckName = deckName,
                decklistText = lines.joinToString("\n")
            )
        )
    }

    private fun extractDeckId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val regex = Regex("""moxfield\.com/decks/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        val match = regex.find(trimmed)
        if (match != null) return match.groupValues[1]
        if (
            !trimmed.contains("/") &&
            !trimmed.contains(" ") &&
            !trimmed.contains("\n") &&
            trimmed.matches(Regex("""[A-Za-z0-9_-]{6,}"""))
        ) {
            return trimmed
        }
        return null
    }
}

class ArchidektDeckImporter(
    private val proxyBaseUrl: String = WorkerDeckProxyClient.DEFAULT_WORKER_PROXY_URL
) : DeckImporter {
    override val sourceName: String = "Archidekt"

    override fun canHandle(urlOrId: String): Boolean {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.contains("archidekt.com/decks/", ignoreCase = true)) return true
        return extractDeckId(trimmed) != null
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> =
        withContext(Dispatchers.IO) {
            val deckId = extractDeckId(urlOrId)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Link o ID Archidekt non valido")
                )

            val apiUrl = "https://archidekt.com/api/decks/$deckId/"
            var connection: HttpURLConnection? = null
            var lastError: Throwable = IllegalStateException("Impossibile contattare Archidekt")

            try {
                connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    )
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Referer", "https://archidekt.com/")
                }

                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_OK) {
                    val rawJson = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val parsed = parseArchidektDeckJson(rawJson)
                    if (parsed.isSuccess) return@withContext parsed
                    lastError = parsed.exceptionOrNull() ?: lastError
                } else {
                    lastError = IllegalStateException("HTTP $code da Archidekt")
                }
            } catch (e: Exception) {
                lastError = e
            } finally {
                connection?.disconnect()
            }

            if (proxyBaseUrl.isNotBlank()) {
                val proxyResult = WorkerDeckProxyClient.fetchFromWorker(
                    proxyBaseUrl = proxyBaseUrl,
                    provider = "archidekt",
                    deckIdentifier = deckId
                )
                if (proxyResult.isSuccess) return@withContext proxyResult
                lastError = proxyResult.exceptionOrNull() ?: lastError
            }

            Result.failure(lastError)
        }

    private fun parseArchidektDeckJson(rawJson: String): Result<ImportedDeckData> {
        val root = JSONObject(rawJson)
        val deckName = root.optString("name").takeIf { it.isNotBlank() }

        val excludedCategories = HashSet<String>()
        val categoriesArray: JSONArray? = root.optJSONArray("categories")
        if (categoriesArray != null) {
            for (i in 0 until categoriesArray.length()) {
                val catObj = categoriesArray.optJSONObject(i) ?: continue
                val catName = catObj.optString("name").trim().lowercase()
                val includedInDeck = catObj.optBoolean("includedInDeck", true)
                if (!includedInDeck || catName == "sideboard" || catName == "maybeboard") {
                    excludedCategories.add(catName)
                }
            }
        }

        val cardsArray = root.optJSONArray("cards")
            ?: return Result.failure(IllegalStateException("Nessuna carta trovata nel deck Archidekt"))

        val commanderQuantities = LinkedHashMap<String, Int>()
        val mainboardQuantities = LinkedHashMap<String, Int>()

        for (i in 0 until cardsArray.length()) {
            val entryObj = cardsArray.optJSONObject(i) ?: continue
            val qty = entryObj.optInt("quantity", 1).coerceAtLeast(1)

            var isExcluded = false
            var isCommander = false
            val entryCategories = entryObj.optJSONArray("categories")
            if (entryCategories != null) {
                for (c in 0 until entryCategories.length()) {
                    val cat = entryCategories.optString(c).trim().lowercase()
                    if (cat in excludedCategories || cat == "sideboard" || cat == "maybeboard") {
                        isExcluded = true
                        break
                    }
                    if (cat == "commander") {
                        isCommander = true
                    }
                }
            }

            if (isExcluded) continue

            val cardObj = entryObj.optJSONObject("card")
            val oracleCardObj = cardObj?.optJSONObject("oracleCard")
            val cardName = oracleCardObj?.optString("name")?.takeIf { it.isNotBlank() }
                ?: cardObj?.optString("name")?.takeIf { it.isNotBlank() }
                ?: entryObj.optString("name").takeIf { it.isNotBlank() }

            if (!cardName.isNullOrBlank()) {
                val cleanName = cardName.trim()
                val targetMap = if (isCommander) commanderQuantities else mainboardQuantities
                targetMap[cleanName] = (targetMap[cleanName] ?: 0) + qty
            }
        }

        val lines = ArrayList<String>(commanderQuantities.size + mainboardQuantities.size)
        commanderQuantities.forEach { (name, qty) -> lines.add("$qty$name") }
        mainboardQuantities.forEach { (name, qty) -> lines.add("$qty$name") }

        if (lines.isEmpty()) {
            return Result.failure(IllegalStateException("Nessuna carta valida trovata nel deck Archidekt"))
        }

        return Result.success(
            ImportedDeckData(
                deckName = deckName,
                decklistText = lines.joinToString("\n")
            )
        )
    }

    private fun extractDeckId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val urlRegex = Regex("""archidekt\.com/decks/(\d+)""", RegexOption.IGNORE_CASE)
        urlRegex.find(trimmed)?.groupValues?.get(1)?.let { return it }
        if (trimmed.matches(Regex("""\d{3,}"""))) return trimmed
        return null
    }
}

class TappedOutDeckImporter(
    private val proxyBaseUrl: String = WorkerDeckProxyClient.DEFAULT_WORKER_PROXY_URL
) : DeckImporter {
    override val sourceName: String = "TappedOut"

    override fun canHandle(urlOrId: String): Boolean {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.contains("tappedout.net/mtg-decks/", ignoreCase = true) ||
            trimmed.contains("tappedout.net/mtg-decks/", ignoreCase = false)
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> =
        withContext(Dispatchers.IO) {
            val slug = extractDeckSlug(urlOrId)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Link TappedOut non valido")
                )

            val exportUrl = "https://tappedout.net/mtg-decks/$slug/?fmt=txt"
            var connection: HttpURLConnection? = null
            var lastError: Throwable = IllegalStateException("Impossibile contattare TappedOut")

            try {
                connection = (URL(exportUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    )
                    setRequestProperty("Accept", "text/plain, text/html, */*")
                    setRequestProperty("Referer", "https://tappedout.net/mtg-decks/$slug/")
                }

                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_OK) {
                    val rawText = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val parsed = parseTappedOutTxtResponse(rawText, slug)
                    if (parsed.isSuccess) return@withContext parsed
                    lastError = parsed.exceptionOrNull() ?: lastError
                } else {
                    lastError = IllegalStateException("HTTP $code da TappedOut")
                }
            } catch (e: Exception) {
                lastError = e
            } finally {
                connection?.disconnect()
            }

            if (proxyBaseUrl.isNotBlank()) {
                val proxyResult = WorkerDeckProxyClient.fetchFromWorker(
                    proxyBaseUrl = proxyBaseUrl,
                    provider = "tappedout",
                    deckIdentifier = slug
                )
                if (proxyResult.isSuccess) return@withContext proxyResult
                lastError = proxyResult.exceptionOrNull() ?: lastError
            }

            Result.failure(lastError)
        }

    private fun parseTappedOutTxtResponse(rawText: String, slug: String): Result<ImportedDeckData> {
        if (rawText.trimStart().startsWith("<!DOCTYPE html", ignoreCase = true) ||
            rawText.trimStart().startsWith("<html", ignoreCase = true)
        ) {
            return Result.failure(
                IllegalStateException("Deck TappedOut privato o protetto da verifica browser")
            )
        }

        val lines = parseTappedOutTxtExport(rawText)
        if (lines.isEmpty()) {
            return Result.failure(IllegalStateException("Nessuna carta trovata nel deck TappedOut"))
        }

        val humanDeckName = slug
            .replace('-', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch -> ch.uppercaseChar() }
            }
            .takeIf { it.isNotBlank() }

        return Result.success(
            ImportedDeckData(
                deckName = humanDeckName,
                decklistText = lines.joinToString("\n")
            )
        )
    }

    private fun parseTappedOutTxtExport(rawText: String): List<String> {
        val result = ArrayList<String>()
        var inExcludedSection = false
        val qtyRegex = Regex("""^(\d+)x?\s+(.+)$""", RegexOption.IGNORE_CASE)

        rawText.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                return@forEach
            }

            val lowerHeader = trimmed.trimEnd(':').lowercase()
            when (lowerHeader) {
                "sideboard", "maybeboard", "acquireboard" -> {
                    inExcludedSection = true
                    return@forEach
                }
                "commander", "commanders", "mainboard", "deck", "companion" -> {
                    inExcludedSection = false
                    return@forEach
                }
            }

            if (inExcludedSection || trimmed.startsWith("//") || trimmed.startsWith("#")) {
                return@forEach
            }

            val withoutTags = trimmed
                .replace(Regex("""\*[^*]+\*"""), "")
                .substringBefore(" (")
                .substringBefore(" [")
                .trim()

            val match = qtyRegex.find(withoutTags)
            if (match != null) {
                val qty = match.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
                val cardName = match.groupValues[2].trim()
                if (cardName.isNotEmpty()) {
                    result.add("$qty$cardName")
                }
            } else if (withoutTags.isNotEmpty()) {
                result.add("1 $withoutTags")
            }
        }

        return result
    }

    private fun extractDeckSlug(input: String): String? {
        val regex = Regex("""tappedout\.net/mtg-decks/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        return regex.find(input.trim())?.groupValues?.get(1)
    }
}

object DeckImporterRegistry {
    private val importers: List<DeckImporter> = listOf(
        ArchidektDeckImporter(),
        TappedOutDeckImporter(),
        MoxfieldDeckImporter()
    )

    fun resolveImporter(urlOrId: String): DeckImporter? {
        return importers.firstOrNull { it.canHandle(urlOrId) }
    }

    suspend fun importFromUrl(urlOrId: String): Result<ImportedDeckData> {
        val cleanInput = urlOrId.trim()
        if (cleanInput.isEmpty()) {
            return Result.failure(IllegalArgumentException("Inserisci un link o ID deck valido"))
        }
        val importer = resolveImporter(cleanInput)
            ?: return Result.failure(
                IllegalArgumentException("Piattaforma o link non supportato")
            )
        return importer.fetchDecklist(cleanInput)
    }
}
