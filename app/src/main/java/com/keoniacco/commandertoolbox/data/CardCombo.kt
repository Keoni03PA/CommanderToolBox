package com.keoniacco.commandertoolbox.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class CardCombo(
    val id: String = "",
    val name: String = "",
    val card1: String,
    val card2: String,
    val explanation: String = ""
)

object ComboCatalog {
    const val DEFAULT_WORKER_URL =
        "https://commander-toolbox-decks.palumbo-g-manuel.workers.dev"

    private const val USER_AGENT = "CommanderToolbox/2.0.0"

    private val multiSpaceRegex = Regex("""\s+""")
    private val comboAssetFiles = listOf(
        "combos/two_card_combos.json",
        "combos/combos_2_cards.json",
        "combos/combos.json"
    )
    private val comboRootArrayKeys = listOf("combos", "data", "results")

    @Volatile
    private var cachedOrderedLists: List<List<CardCombo>>? = null

    @Volatile
    private var cachedAllCombos: List<CardCombo>? = null

    private fun normalize(raw: String): String =
        raw
            .replace("’", "'")
            .replace("‘", "'")
            .replace("`", "'")
            .replace("´", "'")
            .replace(multiSpaceRegex, " ")
            .trim()
            .lowercase(Locale.ROOT)

    private fun nameVariants(raw: String): Set<String> {
        val clean = raw.trim()
        if (clean.isEmpty()) return emptySet()

        val front = clean.substringBefore(" // ").substringBefore("/").trim()
        return buildSet(2) {
            add(normalize(clean))
            if (front.isNotEmpty()) {
                add(normalize(front))
            }
        }
    }

    private fun CardCombo.pairKey(): String =
        "${normalize(card1)}|${normalize(card2)}"

    private fun CardCombo.dedupKey(): String =
        id.trim().ifEmpty { "${pairKey()}|${normalize(name)}" }

    private fun JSONObject.optFirstNonBlank(vararg keys: String): String =
        keys.firstNotNullOfOrNull { key ->
            optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        }.orEmpty()

    /**
     * Carica le liste ordinate di combo a 2 carte dal catalogo locale (assets/combos).
     */
    suspend fun loadOrderedComboLists(
        context: Context,
        forceReload: Boolean = false
    ): List<List<CardCombo>> = withContext(Dispatchers.IO) {
        if (!forceReload) {
            cachedOrderedLists?.let { return@withContext it }
        }

        val buckets = comboAssetFiles.mapNotNull { path ->
            try {
                val jsonText = context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseCombosJson(jsonText).takeIf { it.isNotEmpty() }
            } catch (_: FileNotFoundException) {
                null
            } catch (_: Exception) {
                null
            }
        }

        val result = buckets.toList()
        cachedOrderedLists = result
        cachedAllCombos = result.flatten().distinctBy { it.dedupKey() }
        result
    }

    /**
     * Restituisce tutte le combo a 2 carte caricate in locale.
     */
    suspend fun loadAllCombos(
        context: Context,
        forceReload: Boolean = false
    ): List<CardCombo> = withContext(Dispatchers.IO) {
        if (!forceReload) {
            cachedAllCombos?.let { return@withContext it }
        }
        loadOrderedComboLists(context, forceReload)
        cachedAllCombos.orEmpty()
    }

    /**
     * Cerca combo a 2 carte in locale a partire da un insieme di nomi carta.
     */
    suspend fun findTwoCardCombos(
        context: Context,
        cardNames: Set<String>
    ): List<CardCombo> = withContext(Dispatchers.IO) {
        if (cardNames.isEmpty()) return@withContext emptyList()

        val targetVariants = cardNames
            .flatMap(::nameVariants)
            .filter { it.isNotBlank() }
            .toSet()

        if (targetVariants.isEmpty()) return@withContext emptyList()

        loadAllCombos(context, forceReload = false)
            .filter { combo ->
                val hasCard1 = nameVariants(combo.card1).any { it in targetVariants }
                val hasCard2 = nameVariants(combo.card2).any { it in targetVariants }
                hasCard1 && hasCard2
            }
            .distinctBy { it.id.trim().ifEmpty { it.pairKey() } }
    }

    /**
     * Interrogazione online delle combo tramite Cloudflare Worker.
     * In caso di endpoint non ancora configurato (es. 404/501) o risposta vuota
     * restituisce Result.success(emptyList()) senza bloccare il flusso locale.
     */
    suspend fun findOnlineCombosViaWorker(
        cardNames: Set<String>,
        workerUrl: String = DEFAULT_WORKER_URL
    ): Result<List<CardCombo>> = withContext(Dispatchers.IO) {
        val cleanNames = cardNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanWorker = workerUrl.trim().trimEnd('/')
        if (cleanNames.isEmpty() || cleanWorker.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        val encodedCards = URLEncoder.encode(cleanNames.joinToString("|"), "UTF-8")
        val endpoint = "$cleanWorker?provider=combos&cards=$encodedCards"

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 15000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }

            if (connection.responseCode !in 200..299) {
                return@withContext Result.success(emptyList())
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            if (body.isEmpty()) {
                return@withContext Result.success(emptyList())
            }

            Result.success(parseCombosJson(body))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Combina le combo a 2 carte locali con eventuali combo online restituite dal worker.
     */
    suspend fun findCombosWithLocalAndOnline(
        context: Context,
        cardNames: Set<String>,
        workerUrl: String = DEFAULT_WORKER_URL
    ): Pair<List<CardCombo>, List<CardCombo>> = withContext(Dispatchers.IO) {
        val localCombos = findTwoCardCombos(context, cardNames)
        val onlineCombos = findOnlineCombosViaWorker(cardNames, workerUrl).getOrDefault(emptyList())
        localCombos to onlineCombos
    }

    private fun parseCombosJson(rawJson: String): List<CardCombo> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()

        val array: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val obj = JSONObject(trimmed)
                comboRootArrayKeys.firstNotNullOfOrNull(obj::optJSONArray) ?: JSONArray()
            }
            else -> JSONArray()
        }

        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val card1 = item.optFirstNonBlank("card1", "card_1", "firstCard")
                val card2 = item.optFirstNonBlank("card2", "card_2", "secondCard")
                if (card1.isEmpty() || card2.isEmpty()) continue

                add(
                    CardCombo(
                        id = item.optFirstNonBlank("id"),
                        name = item.optFirstNonBlank("name", "title"),
                        card1 = card1,
                        card2 = card2,
                        explanation = item.optFirstNonBlank("explanation", "description", "steps")
                    )
                )
            }
        }
    }
}
