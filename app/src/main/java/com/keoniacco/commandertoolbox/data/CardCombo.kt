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

    @Volatile
    private var cachedOrderedLists: List<List<CardCombo>>? = null

    @Volatile
    private var cachedAllCombos: List<CardCombo>? = null

    private fun normalize(raw: String): String {
        return raw
            .replace("’", "'")
            .replace("‘", "'")
            .replace("`", "'")
            .replace("´", "'")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    private fun nameVariants(raw: String): Set<String> {
        val clean = raw.trim()
        if (clean.isEmpty()) return emptySet()
        val set = LinkedHashSet<String>(4)
        set.add(normalize(clean))
        val front = clean.substringBefore(" // ").substringBefore("/").trim()
        if (front.isNotEmpty()) {
            set.add(normalize(front))
        }
        return set
    }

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

        val candidateFiles = listOf(
            "combos/two_card_combos.json",
            "combos/combos_2_cards.json",
            "combos/combos.json"
        )

        val buckets = mutableListOf<List<CardCombo>>()
        for (path in candidateFiles) {
            try {
                val jsonText = context.assets.open(path).bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
                val parsed = parseCombosJson(jsonText)
                if (parsed.isNotEmpty()) {
                    buckets.add(parsed)
                }
            } catch (_: FileNotFoundException) {
                // File assente: prosegue
            } catch (_: Exception) {
                // JSON non valido o vuoto: prosegue
            }
        }

        val result = buckets.toList()
        cachedOrderedLists = result
        cachedAllCombos = result.flatten().distinctBy { combo ->
            combo.id.ifBlank { "${normalize(combo.card1)}|${normalize(combo.card2)}|${normalize(combo.name)}" }
        }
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

        val targetVariants: Set<String> = cardNames
            .flatMap { nameVariants(it) }
            .filter { it.isNotBlank() }
            .toSet()

        if (targetVariants.isEmpty()) return@withContext emptyList()

        val allLocal = loadAllCombos(context, forceReload = false)
        allLocal.filter { combo ->
            val c1Vars = nameVariants(combo.card1)
            val c2Vars = nameVariants(combo.card2)
            val hasCard1 = c1Vars.any { it in targetVariants }
            val hasCard2 = c2Vars.any { it in targetVariants }
            hasCard1 && hasCard2
        }.distinctBy { combo ->
            combo.id.ifBlank { "${normalize(combo.card1)}|${normalize(combo.card2)}" }
        }
    }

    /**
     * Interrogazione online delle combo tramite Cloudflare Worker.
     * Pensata per essere già collegata al worker anche prima che l'endpoint / route combo
     * sia completamente configurato lato Worker: in caso di risposta non ancora pronta
     * o vuota restituisce Result.success(emptyList()) senza bloccare il flusso locale.
     */
    suspend fun findOnlineCombosViaWorker(
        cardNames: Set<String>,
        workerUrl: String = DEFAULT_WORKER_URL
    ): Result<List<CardCombo>> = withContext(Dispatchers.IO) {
        val cleanNames = cardNames
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        if (cleanNames.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        val cleanWorker = workerUrl.trim().trimEnd('/')
        if (cleanWorker.isEmpty()) {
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

            val code = connection.responseCode
            if (code !in 200..299) {
                // Worker non ancora impostato per le combo (es. 404/501): ritorna lista vuota gestita
                return@withContext Result.success(emptyList())
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            if (body.isEmpty()) {
                return@withContext Result.success(emptyList())
            }

            val parsed = parseCombosJson(body)
            Result.success(parsed)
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
                obj.optJSONArray("combos")
                    ?: obj.optJSONArray("data")
                    ?: obj.optJSONArray("results")
                    ?: JSONArray()
            }
            else -> JSONArray()
        }

        val out = ArrayList<CardCombo>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val card1 = item.optString("card1")
                .ifBlank { item.optString("card_1") }
                .ifBlank { item.optString("firstCard") }
                .trim()
            val card2 = item.optString("card2")
                .ifBlank { item.optString("card_2") }
                .ifBlank { item.optString("secondCard") }
                .trim()

            if (card1.isEmpty() || card2.isEmpty()) continue

            val id = item.optString("id").trim()
            val name = item.optString("name")
                .ifBlank { item.optString("title") }
                .trim()
            val explanation = item.optString("explanation")
                .ifBlank { item.optString("description") }
                .ifBlank { item.optString("steps") }
                .trim()

            out.add(
                CardCombo(
                    id = id,
                    name = name,
                    card1 = card1,
                    card2 = card2,
                    explanation = explanation
                )
            )
        }
        return out
    }
}
