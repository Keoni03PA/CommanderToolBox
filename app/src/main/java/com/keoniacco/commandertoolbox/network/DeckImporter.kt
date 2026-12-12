package com.keoniacco.commandertoolbox.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ImportedDeckData(
    val deckName: String?,
    val decklistText: String
)

interface DeckImporter {
    val sourceName: String
    fun canHandle(urlOrId: String): Boolean
    suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData>
}

class MoxfieldDeckImporter : DeckImporter {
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

            val endpoints = listOf(
                "https://api2.moxfield.com/v3/decks/all/$deckId",
                "https://api.moxfield.com/v3/decks/all/$deckId"
            )

            var lastError: Throwable = IllegalStateException("Impossibile contattare Moxfield")

            for (apiUrl in endpoints) {
                var connection: HttpURLConnection? = null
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
                        setRequestProperty("Accept", "application/json, text/plain, */*")
                        setRequestProperty("Accept-Language", "en-US,en;q=0.9,it;q=0.8")
                        setRequestProperty("Referer", "https://moxfield.com/")
                        setRequestProperty("Origin", "https://moxfield.com")
                    }

                    val code = connection.responseCode
                    if (code != HttpURLConnection.HTTP_OK) {
                        lastError = IllegalStateException("HTTP $code da Moxfield")
                        continue
                    }

                    val rawJson = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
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

                    val lines = quantitiesByCard.map { (name, qty) -> "$qty $name" }

                    if (lines.isEmpty()) {
                        return@withContext Result.failure(
                            IllegalStateException("Nessuna carta trovata nel deck Moxfield")
                        )
                    }

                    return@withContext Result.success(
                        ImportedDeckData(
                            deckName = deckName,
                            decklistText = lines.joinToString("\n")
                        )
                    )
                } catch (e: Exception) {
                    lastError = e
                } finally {
                    connection?.disconnect()
                }
            }

            Result.failure(lastError)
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

class ArchidektDeckImporter : DeckImporter {
    override val sourceName: String = "Archidekt"

    override fun canHandle(urlOrId: String): Boolean {
        return urlOrId.contains("archidekt.com/decks/", ignoreCase = true)
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> {
        return Result.failure(
            UnsupportedOperationException("Importazione da Archidekt non ancora implementata")
        )
    }
}

class TappedOutDeckImporter : DeckImporter {
    override val sourceName: String = "TappedOut"

    override fun canHandle(urlOrId: String): Boolean {
        return urlOrId.contains("tappedout.net/mtg-decks/", ignoreCase = true)
    }

    override suspend fun fetchDecklist(urlOrId: String): Result<ImportedDeckData> {
        return Result.failure(
            UnsupportedOperationException("Importazione da TappedOut non ancora implementata")
        )
    }
}

object DeckImporterRegistry {
    private val importers: List<DeckImporter> = listOf(
        MoxfieldDeckImporter(),
        ArchidektDeckImporter(),
        TappedOutDeckImporter()
    )

    fun resolveImporter(urlOrId: String): DeckImporter? {
        return importers.firstOrNull { it.canHandle(urlOrId) }
    }

    suspend fun importFromUrl(urlOrId: String): Result<ImportedDeckData> {
        val importer = resolveImporter(urlOrId)
            ?: return Result.failure(
                IllegalArgumentException("Piattaforma o link non supportato")
            )
        return importer.fetchDecklist(urlOrId)
    }
}
