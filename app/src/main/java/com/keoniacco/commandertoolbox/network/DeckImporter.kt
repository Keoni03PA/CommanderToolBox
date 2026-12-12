package com.keoniacco.commandertoolbox.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class ImportedDeckData(
    val deckName: String?,
    val decklistText: String
)

interface DeckImporter {
    val sourceName: String
    fun canHandle(urlOrId: String): Boolean
    suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData>
}

private const val APP_USER_AGENT = "CommanderToolbox/2.0"
private const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

private data class HttpResponsePayload(
    val code: Int,
    val body: String
)

private fun executeHttpGet(
    urlString: String,
    headers: Map<String, String>,
    connectTimeoutMs: Int = 15000,
    readTimeoutMs: Int = 20000
): HttpResponsePayload {
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            requestMethod = "GET"
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

        val code = connection.responseCode
        val body = try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        }

        HttpResponsePayload(code = code, body = body)
    } finally {
        connection?.disconnect()
    }
}

private object WorkerDeckProxyClient {
    const val DEFAULT_WORKER_PROXY_URL = "https://commander-toolbox-decks.palumbo-g-manuel.workers.dev"

    fun fetchFromWorker(
        proxyBaseUrl: String,
        provider: String,
        deckIdentifier: String
    ): Result<ImportedDeckData> {
        val cleanBase = proxyBaseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) {
            return Result.failure(IllegalStateException("URL proxy Worker non configurato"))
        }

        return try {
            val encodedProvider = URLEncoder.encode(provider, "UTF-8")
            val encodedDeck = URLEncoder.encode(deckIdentifier.trim(), "UTF-8")
            val endpoint = "$cleanBase?provider=$encodedProvider&deck=$encodedDeck"

            val response = executeHttpGet(
                urlString = endpoint,
                headers = mapOf(
                    "User-Agent" to APP_USER_AGENT,
                    "Accept" to "application/json"
                )
            )

            if (response.code != HttpURLConnection.HTTP_OK) {
                val serverError = extractWorkerError(response.body)
                return Result.failure(
                    IllegalStateException(serverError ?: "HTTP ${response.code} dal proxy Worker")
                )
            }

            val trimmed = response.body.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalStateException("Risposta vuota dal Worker"))
            }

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

    private val deckUrlRegex = Regex("""moxfield\.com/decks/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    private val deckIdRegex = Regex("""[A-Za-z0-9_-]{6,}""")

    override fun canHandle(urlOrId: String): Boolean {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.contains("moxfield.com/decks/", ignoreCase = true) || extractDeckId(trimmed) != null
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
        return try {
            val response = executeHttpGet(
                urlString = apiUrl,
                headers = mapOf(
                    "User-Agent" to BROWSER_USER_AGENT,
                    "Accept" to "application/json, text/plain, */*",
                    "Accept-Language" to "en-US,en;q=0.9,it;q=0.8",
                    "Referer" to "https://moxfield.com/",
                    "Origin" to "https://moxfield.com"
                )
            )
            if (response.code != HttpURLConnection.HTTP_OK) {
                Result.failure(IllegalStateException("HTTP ${response.code} da Moxfield"))
            } else {
                Result.success(response.body)
            }
        } catch (e: Exception) {
            Result.failure(e)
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
                val cardName = entryObj.optJSONObject("card")?.optString("name")?.takeIf { it.isNotBlank() }
                    ?: entryObj.optString("cardName").takeIf { it.isNotBlank() }
                if (!cardName.isNullOrBlank()) {
                    val cleanName = cardName.trim()
                    quantitiesByCard[cleanName] = (quantitiesByCard[cleanName] ?: 0) + qty
                }
            }
        }

        val boardsSource = root.optJSONObject("boards") ?: root
        listOf("commanders", "companions", "mainboard").forEach { boardName ->
            appendBoard(boardsSource.optJSONObject(boardName))
        }

        val lines = quantitiesByCard.map { (name, qty) -> "$qty $name" }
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
        deckUrlRegex.find(trimmed)?.groupValues?.get(1)?.let { return it }
        if (
            !trimmed.contains("/") &&
            !trimmed.contains(" ") &&
            !trimmed.contains("\n") &&
            trimmed.matches(deckIdRegex)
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

    private val deckUrlRegex = Regex("""archidekt\.com/decks/(\d+)""", RegexOption.IGNORE_CASE)
    private val deckIdRegex = Regex("""\d{3,}""")

    override fun canHandle(urlOrId: String): Boolean {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.contains("archidekt.com/decks/", ignoreCase = true) || extractDeckId(trimmed) != null
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> =
        withContext(Dispatchers.IO) {
            val deckId = extractDeckId(urlOrId)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Link o ID Archidekt non valido")
                )

            val apiUrl = "https://archidekt.com/api/decks/$deckId/"
            var lastError: Throwable = IllegalStateException("Impossibile contattare Archidekt")

            try {
                val response = executeHttpGet(
                    urlString = apiUrl,
                    headers = mapOf(
                        "User-Agent" to BROWSER_USER_AGENT,
                        "Accept" to "application/json",
                        "Referer" to "https://archidekt.com/"
                    )
                )
                if (response.code == HttpURLConnection.HTTP_OK) {
                    val parsed = parseArchidektDeckJson(response.body)
                    if (parsed.isSuccess) return@withContext parsed
                    lastError = parsed.exceptionOrNull() ?: lastError
                } else {
                    lastError = IllegalStateException("HTTP ${response.code} da Archidekt")
                }
            } catch (e: Exception) {
                lastError = e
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
                val catName = catObj.optString("name").trim().lowercase(Locale.ROOT)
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
                    val cat = entryCategories.optString(c).trim().lowercase(Locale.ROOT)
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

        val lines = buildList(commanderQuantities.size + mainboardQuantities.size) {
            commanderQuantities.forEach { (name, qty) -> add("$qty $name") }
            mainboardQuantities.forEach { (name, qty) -> add("$qty $name") }
        }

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
        deckUrlRegex.find(trimmed)?.groupValues?.get(1)?.let { return it }
        if (trimmed.matches(deckIdRegex)) return trimmed
        return null
    }
}

class TappedOutDeckImporter(
    private val proxyBaseUrl: String = WorkerDeckProxyClient.DEFAULT_WORKER_PROXY_URL
) : DeckImporter {
    override val sourceName: String = "TappedOut"

    private val deckUrlRegex = Regex("""tappedout\.net/mtg-decks/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    private val qtyRegex = Regex("""^(\d+)x?\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val starTagRegex = Regex("""\*[^*]+\*""")

    override fun canHandle(urlOrId: String): Boolean {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.contains("tappedout.net/mtg-decks/", ignoreCase = true)
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> =
        withContext(Dispatchers.IO) {
            val slug = extractDeckSlug(urlOrId)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Link TappedOut non valido")
                )

            val exportUrl = "https://tappedout.net/mtg-decks/$slug/?fmt=txt"
            var lastError: Throwable = IllegalStateException("Impossibile contattare TappedOut")

            try {
                val response = executeHttpGet(
                    urlString = exportUrl,
                    headers = mapOf(
                        "User-Agent" to BROWSER_USER_AGENT,
                        "Accept" to "text/plain, text/html, */*",
                        "Referer" to "https://tappedout.net/mtg-decks/$slug/"
                    )
                )
                if (response.code == HttpURLConnection.HTTP_OK) {
                    val parsed = parseTappedOutTxtResponse(response.body, slug)
                    if (parsed.isSuccess) return@withContext parsed
                    lastError = parsed.exceptionOrNull() ?: lastError
                } else {
                    lastError = IllegalStateException("HTTP ${response.code} da TappedOut")
                }
            } catch (e: Exception) {
                lastError = e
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
        val start = rawText.trimStart()
        if (start.startsWith("<!DOCTYPE html", ignoreCase = true) ||
            start.startsWith("<html", ignoreCase = true)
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

        rawText.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@forEach

            val lowerHeader = trimmed.trimEnd(':').lowercase(Locale.ROOT)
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
                .replace(starTagRegex, "")
                .substringBefore(" (")
                .substringBefore(" [")
                .trim()

            val match = qtyRegex.find(withoutTags)
            if (match != null) {
                val qty = match.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
                val cardName = match.groupValues[2].trim()
                if (cardName.isNotEmpty()) {
                    result.add("$qty $cardName")
                }
            } else if (withoutTags.isNotEmpty()) {
                result.add("1 $withoutTags")
            }
        }

        return result
    }

    private fun extractDeckSlug(input: String): String? {
        return deckUrlRegex.find(input.trim())?.groupValues?.get(1)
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
