package com.keoniacco.commandertoolbox.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class CardCombo(
    val id: String,
    val name: String,
    val card1: String,
    val card2: String,
    val explanation: String
)

object ComboCatalog {
    const val DEFAULT_ASSET_PATH = "combos/infinite_two_card_combos.json"

    private val multiSpaceRegex = Regex("\\s+")
    private val cacheMutex = Mutex()

    @Volatile
    private var cachedAssetPath: String? = null

    @Volatile
    private var cachedCombos: List<CardCombo>? = null

    private val fallbackTestCombos = listOf(
        CardCombo(
            id = "test_combo_1",
            name = "Combo Test 1",
            card1 = "Sol Ring",
            card2 = "Command Tower",
            explanation = "Combo di test definita direttamente in Kotlin."
        ),
        CardCombo(
            id = "test_combo_2",
            name = "Combo Test 2",
            card1 = "Arcane Signet",
            card2 = "Path to Exile",
            explanation = "Seconda combo di test definita direttamente in Kotlin."
        )
    )

    suspend fun loadAllCombos(
        context: Context,
        assetPath: String = DEFAULT_ASSET_PATH,
        forceReload: Boolean = false
    ): List<CardCombo> = withContext(Dispatchers.IO) {
        if (!forceReload && cachedAssetPath == assetPath && cachedCombos != null) {
            return@withContext cachedCombos!!
        }

        cacheMutex.withLock {
            if (!forceReload && cachedAssetPath == assetPath && cachedCombos != null) {
                return@withLock cachedCombos!!
            }

            val loaded = readCombosFromAsset(context.applicationContext, assetPath)
            cachedAssetPath = assetPath
            cachedCombos = loaded
            loaded
        }
    }

    suspend fun findTwoCardCombos(
        context: Context,
        deckCardNames: Set<String>,
        assetPath: String = DEFAULT_ASSET_PATH,
        forceReload: Boolean = false
    ): List<CardCombo> = withContext(Dispatchers.IO) {
        val combos = loadAllCombos(context, assetPath, forceReload)
        findCombosInLocalList(deckCardNames, combos)
    }

    fun findCombosInLocalList(
        deckCardNames: Set<String>,
        allKnown: List<CardCombo>
    ): List<CardCombo> {
        val deckKeys = buildDeckLookupKeys(deckCardNames)
        if (deckKeys.isEmpty() || allKnown.isEmpty()) return emptyList()

        return allKnown.filter { combo ->
            val c1Full = normalizeCardKey(combo.card1)
            val c2Full = normalizeCardKey(combo.card2)
            val c1Front = normalizeCardKey(combo.card1.substringBefore(" // "))
            val c2Front = normalizeCardKey(combo.card2.substringBefore(" // "))

            val hasCard1 = (c1Full.isNotEmpty() && deckKeys.contains(c1Full)) ||
                (c1Front.isNotEmpty() && deckKeys.contains(c1Front))
            val hasCard2 = (c2Full.isNotEmpty() && deckKeys.contains(c2Full)) ||
                (c2Front.isNotEmpty() && deckKeys.contains(c2Front))

            val sameCard = (c1Full.isNotEmpty() && c1Full == c2Full) ||
                (c1Front.isNotEmpty() && c1Front == c2Front)

            hasCard1 && hasCard2 && !sameCard
        }
    }

    suspend fun clearCache() {
        cacheMutex.withLock {
            cachedAssetPath = null
            cachedCombos = null
        }
    }

    private fun readCombosFromAsset(context: Context, assetPath: String): List<CardCombo> {
        return try {
            val jsonText = context.assets.open(assetPath)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val array = JSONArray(jsonText)

            val result = ArrayList<CardCombo>(array.length())
            val seenIds = HashSet<String>(array.length())

            for (i in 0 until array.length()) {
                val obj: JSONObject = array.optJSONObject(i) ?: continue
                val card1 = obj.optString("card1", "").trim()
                val card2 = obj.optString("card2", "").trim()
                if (card1.isEmpty() || card2.isEmpty()) continue

                val rawId = obj.optString("id", "").trim()
                val id = if (rawId.isNotEmpty()) rawId else "combo_$i"
                if (!seenIds.add(id)) continue

                val name = obj.optString("name", "").trim().ifEmpty { "$card1 + $card2" }
                val explanation = obj.optString("explanation", "").trim()
                    .ifEmpty { "Combo infinita a 2 carte rilevata." }

                result.add(
                    CardCombo(
                        id = id,
                        name = name,
                        card1 = card1,
                        card2 = card2,
                        explanation = explanation
                    )
                )
            }
            if (result.isEmpty()) fallbackTestCombos else result
        } catch (_: Exception) {
            fallbackTestCombos
        }
    }

    private fun buildDeckLookupKeys(deckCardNames: Set<String>): Set<String> {
        val keys = HashSet<String>(deckCardNames.size * 2)
        for (raw in deckCardNames) {
            val full = normalizeCardKey(raw)
            if (full.isNotEmpty()) {
                keys.add(full)
                val front = normalizeCardKey(raw.substringBefore(" // "))
                if (front.isNotEmpty()) {
                    keys.add(front)
                }
            }
        }
        return keys
    }

    private fun normalizeCardKey(raw: String): String {
        return raw.trim()
            .replace(multiSpaceRegex, " ")
            .lowercase()
    }
}
