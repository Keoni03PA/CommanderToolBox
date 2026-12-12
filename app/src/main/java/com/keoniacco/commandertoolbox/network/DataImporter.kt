package com.keoniacco.commandertoolbox.network

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.keoniacco.commandertoolbox.models.CardDao
import com.keoniacco.commandertoolbox.models.CardEntity
import com.keoniacco.commandertoolbox.utils.defaultGameChangerCardNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class DataImporter(
    private val cardDao: CardDao,
    private val workerProxyUrl: String = DEFAULT_WORKER_PROXY_URL
) {
    companion object {
        const val DEFAULT_WORKER_PROXY_URL =
            "https://commander-toolbox-decks.palumbo-g-manuel.workers.dev"
        private const val SCRYFALL_BULK_INDEX_URL = "https://api.scryfall.com/bulk-data"
        private const val LEGACY_STATIC_BULK_URL =
            "https://data.scryfall.io/oracle-cards/oracle-cards-default.json"
        private const val USER_AGENT = "CommanderToolbox/1.9.0"

        private val multiSpaceRegex = Regex("""\s+""")

        private fun normalizeCardLookupName(raw: String): String {
            return raw
                .replace("’", "'")
                .replace("‘", "'")
                .replace("`", "'")
                .replace("´", "'")
                .replace(multiSpaceRegex, " ")
                .trim()
                .lowercase(Locale.ROOT)
        }

        fun isGameChanger(
            cardName: String,
            gameChangerNames: Set<String> = defaultGameChangerCardNames
        ): Boolean {
            val clean = normalizeCardLookupName(cardName)
            if (clean.isEmpty() || gameChangerNames.isEmpty()) return false

            val normalizedPool = gameChangerNames
                .map(::normalizeCardLookupName)
                .filter { it.isNotEmpty() }
                .toSet()

            if (clean in normalizedPool) return true

            val frontDoubleSlash = clean.substringBefore(" // ").trim()
            if (frontDoubleSlash.isNotEmpty() && frontDoubleSlash in normalizedPool) return true

            val frontSingleSlash = clean.substringBefore("/").trim()
            if (frontSingleSlash.isNotEmpty() && frontSingleSlash in normalizedPool) return true

            return false
        }
    }

    suspend fun importAllChunksFromAssets(
        context: Context,
        folderName: String = "cards_db",
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        val explicitFiles = (1..33).map { index ->
            "cards_${index.toString().padStart(3, '0')}.json"
        }

        var totalImported = 0
        explicitFiles.forEachIndexed { fileIndex, fileName ->
            val assetPath = "$folderName/$fileName"
            val progress = 0.10f + ((fileIndex.toFloat() / explicitFiles.size.toFloat()) * 0.85f)
            onProgress(progress, "Caricamento $fileName (${fileIndex + 1}/${explicitFiles.size})...")

            try {
                context.assets.open(assetPath).use { inputStream ->
                    totalImported += parseStreamIntoDatabase(inputStream, totalImported)
                }
            } catch (_: FileNotFoundException) {
                // Chunk assente: prosegue
            }
        }

        onProgress(0.98f, "Importate $totalImported carte locali")
        totalImported
    }

    suspend fun importStream(
        inputStream: InputStream,
        startIndex: Int = 0
    ): Int = withContext(Dispatchers.IO) {
        parseStreamIntoDatabase(inputStream, startIndex)
    }

    suspend fun syncDatabaseFromUrl(
        bulkUrl: String? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        onProgress(0.10f, "Recupero link bulk aggiornato da Scryfall...")

        val resolvedSource = resolveScryfallBulkSource(
            requestedUrl = bulkUrl,
            onProgress = onProgress
        )

        var connection: HttpURLConnection? = null
        try {
            val targetUrl = resolvedSource.downloadUrl
            onProgress(0.20f, "Connessione allo stream bulk Scryfall...")

            connection = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 90000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Errore HTTP ${connection.responseCode} su bulk Scryfall")
            }

            onProgress(0.25f, "Importazione carte in corso...")
            val importedCount = parseStreamIntoDatabase(connection.inputStream, 0) { count ->
                val estimatedProgress = (0.25f + (count / 35000f) * 0.68f).coerceIn(0.25f, 0.93f)
                onProgress(estimatedProgress, "Importate $count carte...")
            }

            onProgress(0.98f, "Completato: $importedCount carte salvate")
            importedCount
        } finally {
            connection?.disconnect()
        }
    }

    private data class ResolvedBulkSource(
        val downloadUrl: String
    )

    private fun resolveScryfallBulkSource(
        requestedUrl: String?,
        onProgress: (Float, String) -> Unit
    ): ResolvedBulkSource {
        val cleanRequested = requestedUrl?.trim().orEmpty()
        val shouldResolveDynamic = cleanRequested.isEmpty() ||
            cleanRequested.equals(LEGACY_STATIC_BULK_URL, ignoreCase = true) ||
            cleanRequested.contains("bulk-data", ignoreCase = true)

        if (!shouldResolveDynamic) {
            return ResolvedBulkSource(downloadUrl = cleanRequested)
        }

        var lastError: Throwable? = null

        // 1. Tentativo diretto sull'indice ufficiale /bulk-data di Scryfall
        try {
            val directUri = fetchOracleDownloadUriFromEndpoint(SCRYFALL_BULK_INDEX_URL)
            if (!directUri.isNullOrBlank()) {
                return ResolvedBulkSource(downloadUrl = directUri)
            }
            lastError = IllegalStateException("download_uri oracle_cards non trovato su Scryfall")
        } catch (e: Exception) {
            lastError = e
        }

        // 2. Fallback tramite Cloudflare Worker (provider=scryfall)
        val cleanWorker = workerProxyUrl.trim().trimEnd('/')
        if (cleanWorker.isNotEmpty()) {
            onProgress(0.15f, "Risoluzione bulk Scryfall tramite Worker...")
            val workerEndpoint = "$cleanWorker?provider=scryfall&type=oracle_cards"
            try {
                val workerUri = fetchOracleDownloadUriFromEndpoint(workerEndpoint)
                if (!workerUri.isNullOrBlank()) {
                    return ResolvedBulkSource(downloadUrl = workerUri)
                }
                lastError = IllegalStateException("downloadUri non valido restituito dal Worker")
            } catch (e: Exception) {
                lastError = e
            }
        }

        if (cleanRequested.isNotEmpty() && !cleanRequested.equals(LEGACY_STATIC_BULK_URL, ignoreCase = true)) {
            return ResolvedBulkSource(downloadUrl = cleanRequested)
        }

        throw lastError ?: IllegalStateException("Impossibile risolvere l'URL bulk di Scryfall")
    }

    private fun fetchOracleDownloadUriFromEndpoint(endpointUrl: String): String? {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 25000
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
                val workerErr = try {
                    JSONObject(body).optString("error").takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                }
                throw IllegalStateException(workerErr ?: "HTTP $code da $endpointUrl")
            }

            val trimmed = body.trim()
            if (trimmed.startsWith("{")) {
                val root = JSONObject(trimmed)
                val directDownloadUri = root.optString("downloadUri").trim()
                    .ifEmpty { root.optString("download_uri").trim() }
                if (directDownloadUri.isNotEmpty()) {
                    return directDownloadUri
                }

                val dataArray: JSONArray? = root.optJSONArray("data")
                if (dataArray != null) {
                    var fallbackOracleUri: String? = null
                    for (i in 0 until dataArray.length()) {
                        val item = dataArray.optJSONObject(i) ?: continue
                        val type = item.optString("type").trim()
                        val uri = item.optString("download_uri").trim()
                            .ifEmpty { item.optString("downloadUri").trim() }
                        if (uri.isNotEmpty()) {
                            if (type.equals("oracle_cards", ignoreCase = true)) {
                                return uri
                            }
                            if (fallbackOracleUri == null && type.contains("oracle", ignoreCase = true)) {
                                fallbackOracleUri = uri
                            }
                        }
                    }
                    if (!fallbackOracleUri.isNullOrBlank()) {
                        return fallbackOracleUri
                    }
                }
            }

            return null
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun parseStreamIntoDatabase(
        inputStream: InputStream,
        startIndex: Int,
        onBatchInserted: ((Int) -> Unit)? = null
    ): Int {
        var importedCount = 0
        val batch = ArrayList<CardEntity>(500)

        JsonReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                return 0
            }
            reader.beginArray()
            var index = startIndex

            while (reader.hasNext()) {
                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                    val entity = readSingleCardObject(reader, index++)
                    if (entity != null) {
                        batch.add(entity)
                        importedCount++
                    }
                } else {
                    reader.skipValue()
                }

                if (batch.size >= 500) {
                    cardDao.insertAll(batch)
                    batch.clear()
                    onBatchInserted?.invoke(importedCount)
                }
            }
            reader.endArray()
        }

        if (batch.isNotEmpty()) {
            cardDao.insertAll(batch)
            onBatchInserted?.invoke(importedCount)
        }

        return importedCount
    }

    private fun readSingleCardObject(reader: JsonReader, index: Int): CardEntity? {
        var id = ""
        var name = ""
        var typeLine = ""
        var oracleText = ""
        var cmc = 0.0
        var imageUrl = ""
        var legalCommander = true
        var priceEur = "N/D"
        var priceEurFoil = "N/D"
        var priceUsd = "N/D"
        var priceUsdFoil = "N/D"

        val faceOracleTexts = ArrayList<String>(2)
        var firstFaceImageUrl = ""

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "id" -> id = readNullableString(reader)
                "name" -> name = readNullableString(reader).trim()
                "type_line" -> typeLine = readNullableString(reader)
                "oracle_text" -> oracleText = readNullableString(reader)
                "cmc" -> {
                    if (reader.peek() == JsonToken.NUMBER) {
                        val value = reader.nextDouble()
                        cmc = if (value.isNaN() || value.isInfinite()) 0.0 else value
                    } else {
                        reader.skipValue()
                    }
                }
                "image_uris" -> {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        imageUrl = readBestImageUrl(reader)
                    } else {
                        reader.skipValue()
                    }
                }
                "card_faces" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray()
                        var faceIndex = 0
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                var faceOracle = ""
                                var faceImg = ""
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "oracle_text" -> faceOracle = readNullableString(reader).trim()
                                        "image_uris" -> {
                                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                                faceImg = readBestImageUrl(reader)
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                                if (faceOracle.isNotEmpty()) {
                                    faceOracleTexts.add(faceOracle)
                                }
                                if (faceIndex == 0 && faceImg.isNotEmpty()) {
                                    firstFaceImageUrl = faceImg
                                }
                                faceIndex++
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endArray()
                    } else {
                        reader.skipValue()
                    }
                }
                "legalities" -> {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            if (reader.nextName() == "commander") {
                                val status = readNullableString(reader).lowercase()
                                legalCommander = status == "legal" || status == "restricted"
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                    } else {
                        reader.skipValue()
                    }
                }
                "prices" -> {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "eur" -> priceEur = sanitizePrice(readNullableString(reader))
                                "eur_foil" -> priceEurFoil = sanitizePrice(readNullableString(reader))
                                "usd" -> priceUsd = sanitizePrice(readNullableString(reader))
                                "usd_foil" -> priceUsdFoil = sanitizePrice(readNullableString(reader))
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (name.isEmpty()) return null

        val finalId = id.ifEmpty { "${name.lowercase()}_$index" }
        val finalOracle = oracleText.ifEmpty { faceOracleTexts.joinToString("\n//\n") }
        val finalImage = imageUrl.ifEmpty { firstFaceImageUrl }

        return CardEntity(
            id = finalId,
            name = name,
            typeLine = typeLine,
            oracleText = finalOracle,
            imageUrl = finalImage,
            cmc = cmc,
            isLegalCommander = legalCommander,
            hasDataError = false,
            priceEur = priceEur,
            priceEurFoil = priceEurFoil,
            priceUsd = priceUsd,
            priceUsdFoil = priceUsdFoil
        )
    }

    private fun readBestImageUrl(reader: JsonReader): String {
        var normalUrl = ""
        var largeUrl = ""
        var borderCropUrl = ""

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "normal" -> normalUrl = readNullableString(reader)
                "large" -> largeUrl = readNullableString(reader)
                "border_crop" -> borderCropUrl = readNullableString(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        return normalUrl.ifEmpty { largeUrl.ifEmpty { borderCropUrl } }
    }

    private fun sanitizePrice(raw: String): String {
        val clean = raw.trim()
        return if (clean.isEmpty() || clean.equals("null", ignoreCase = true)) {
            "N/D"
        } else {
            clean
        }
    }

    private fun readNullableString(reader: JsonReader): String {
        return if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            ""
        } else {
            reader.nextString()
        }
    }
}

