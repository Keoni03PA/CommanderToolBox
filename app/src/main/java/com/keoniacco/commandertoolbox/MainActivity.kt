package com.keoniacco.commandertoolbox

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.keoniacco.commandertoolbox.data.AppDatabase
import com.keoniacco.commandertoolbox.data.CardCombo
import com.keoniacco.commandertoolbox.data.ComboCatalog
import com.keoniacco.commandertoolbox.data.RulingsCatalog
import com.keoniacco.commandertoolbox.models.CardEntity
import com.keoniacco.commandertoolbox.models.sanitizeCardEntities
import com.keoniacco.commandertoolbox.network.DataImporter
import com.keoniacco.commandertoolbox.network.DeckImporterRegistry
import com.keoniacco.commandertoolbox.utils.DeckEvaluation
import com.keoniacco.commandertoolbox.utils.EntryStatus
import com.keoniacco.commandertoolbox.utils.ParsedDeckEntry
import com.keoniacco.commandertoolbox.utils.SavedDeck
import com.keoniacco.commandertoolbox.utils.SpellbookBracketEstimate
import com.keoniacco.commandertoolbox.utils.evaluateDeck
import com.keoniacco.commandertoolbox.utils.fetchScryfallAlternativeCard
import com.keoniacco.commandertoolbox.utils.fetchSpellbookBracketEstimate
import com.keoniacco.commandertoolbox.utils.findGameChangersInEntries
import com.keoniacco.commandertoolbox.utils.parseDecklistText
import com.keoniacco.commandertoolbox.utils.resolveEntriesWithScryfallAlternatives
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

private const val LOCAL_ASSETS_FOLDER = "cards_db"
private const val TOTAL_ASSET_CHUNKS = 33
private const val DEFAULT_ASSET_BG_PATH = "backgrounds/default_bg.jpg"
private const val DEFAULT_SCRYFALL_BG_URL =
    "https://cards.scryfall.io/border_crop/front/c/f/cf3a5253-1463-47e3-8a0a-da3d6b677a28.jpg?1562639752"
private const val INITIAL_COMMANDER_SCORE = 40
private const val MAX_COMMANDER_DAMAGE = 21
private const val MIN_PLAYERS = 2
private const val MAX_PLAYERS = 10
private const val DEVELOPER_MOXFIELD_URL =
    "https://www.moxfield.com/users/KeoniAcco"
private const val DEVELOPER_ARCHIDEKT_URL =
    "https://archidekt.com/u/KeoniAcco"
private const val DEVELOPER_GITHUB_URL =
    "https://github.com/Keoni03PA"

private data class CardRulingItem(
    val source: String,
    val publishedAt: String,
    val comment: String
)

private suspend fun fetchCardRulingsFromScryfall(card: CardEntity): Result<List<CardRulingItem>> =
    withContext(Dispatchers.IO) {
        val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        val endpoint = if (uuidRegex.matches(card.id.trim())) {
            "https://api.scryfall.com/cards/${card.id.trim()}/rulings"
        } else {
            val encodedName = URLEncoder.encode(card.name.trim(), "UTF-8")
            "https://api.scryfall.com/cards/named?exact=$encodedName"
        }

        var connection: HttpURLConnection? = null
        try {
            val rulingsUrl = if (endpoint.endsWith("/rulings")) {
                endpoint
            } else {
                val cardConn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "CommanderToolbox/1.0")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (cardConn.responseCode != HttpURLConnection.HTTP_OK) {
                        return@withContext Result.failure(
                            IllegalStateException("HTTP ${cardConn.responseCode} su ricerca carta")
                        )
                    }
                    val cardBody = cardConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val rulingsUri = JSONObject(cardBody).optString("rulings_uri")
                    if (rulingsUri.isBlank()) {
                        return@withContext Result.success(emptyList())
                    }
                    rulingsUri
                } finally {
                    cardConn.disconnect()
                }
            }

            connection = (URL(rulingsUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 15000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "CommanderToolbox/1.0")
                setRequestProperty("Accept", "application/json")
            }

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(
                    IllegalStateException("HTTP ${connection.responseCode} su ruling")
                )
            }

            val rawBody = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val dataArray: JSONArray = JSONObject(rawBody).optJSONArray("data") ?: JSONArray()
            val items = mutableListOf<CardRulingItem>()
            for (i in 0 until dataArray.length()) {
                val obj = dataArray.optJSONObject(i) ?: continue
                val comment = obj.optString("comment").trim()
                if (comment.isNotEmpty()) {
                    items.add(
                        CardRulingItem(
                            source = obj.optString("source").trim().uppercase(Locale.ROOT),
                            publishedAt = obj.optString("published_at").trim(),
                            comment = comment
                        )
                    )
                }
            }
            Result.success(items)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

private fun buildExplicitAssetChunkPaths(
    folderName: String = LOCAL_ASSETS_FOLDER,
    count: Int = TOTAL_ASSET_CHUNKS
): List<String> {
    return (1..count).map { index ->
        val padded = index.toString().padStart(3, '0')
        "$folderName/cards_$padded.json"
    }
}

private fun formatNetworkErrorMessage(throwable: Throwable): String {
    var current: Throwable? = throwable
    while (current != null) {
        if (current is SecurityException) {
            return "Errore di connessione: SecurityException (${current.localizedMessage ?: "permesso di rete negato"})"
        }
        current = current.cause
    }

    val rawMsg = throwable.localizedMessage?.takeIf { it.isNotBlank() }.orEmpty()
    val combined = "${throwable.javaClass.simpleName}: $rawMsg".trim().removeSuffix(":")
    val httpCode = Regex("""\bHTTP\s+(\d{3})\b""", RegexOption.IGNORE_CASE)
        .find(combined)?.groupValues?.get(1)
        ?: Regex("""\b([45]\d{2})\b""").find(rawMsg)?.groupValues?.get(1)

    return when {
        httpCode != null && rawMsg.isNotBlank() -> "Errore di connessione: HTTP $httpCode ($rawMsg)"
        httpCode != null -> "Errore di connessione: HTTP $httpCode"
        combined.isNotBlank() -> "Errore di connessione: $combined"
        else -> "Errore di connessione: sconosciuto"
    }
}

private fun normalizeCardNameForMatch(raw: String): String {
    return raw
        .replace("’", "'")
        .replace("‘", "'")
        .replace("`", "'")
        .replace("´", "'")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .lowercase(Locale.ROOT)
}

private fun expandCardLookupVariants(rawName: String): Set<String> {
    val clean = rawName.trim()
    if (clean.isEmpty()) return emptySet()
    val out = LinkedHashSet<String>(4)
    out.add(clean)
    val frontFace = clean.substringBefore(" // ").substringBefore("/").trim()
    if (frontFace.isNotEmpty()) {
        out.add(frontFace)
    }
    val normalized = clean
        .replace("’", "'")
        .replace("‘", "'")
        .replace(Regex("""\s+"""), " ")
        .trim()
    if (normalized.isNotEmpty()) {
        out.add(normalized)
        val normFront = normalized.substringBefore(" // ").substringBefore("/").trim()
        if (normFront.isNotEmpty()) {
            out.add(normFront)
        }
    }
    return out
}

private fun extractComboLookupCardNames(entries: List<ParsedDeckEntry>): Set<String> {
    val result = LinkedHashSet<String>(entries.size * 2)
    entries.forEach { entry ->
        entry.matchedCard?.name?.trim()?.takeIf { it.isNotBlank() }?.let { matchedName ->
            result.addAll(expandCardLookupVariants(matchedName))
        }
        entry.cardName.trim().takeIf { it.isNotBlank() }?.let { rawEntryName ->
            result.addAll(expandCardLookupVariants(rawEntryName))
        }
    }
    return result
}

private fun comboInvolvesCard(combo: CardCombo, cardName: String): Boolean {
    val targetKeys = expandCardLookupVariants(cardName).map { normalizeCardNameForMatch(it) }.toSet()
    if (targetKeys.isEmpty()) return false

    val c1Keys = expandCardLookupVariants(combo.card1).map { normalizeCardNameForMatch(it) }.toSet()
    val c2Keys = expandCardLookupVariants(combo.card2).map { normalizeCardNameForMatch(it) }.toSet()

    return targetKeys.any { it in c1Keys || it in c2Keys }
}

private sealed interface SearchListItem {
    val key: String

    data class CardItem(val card: CardEntity) : SearchListItem {
        override val key: String = "card_${card.id}_${card.name}"
    }

    data class ComboItem(
        val anchorCard: CardEntity,
        val combo: CardCombo,
        val partnerCardName: String
    ) : SearchListItem {
        override val key: String = "combo_${anchorCard.id}_${combo.id}_${combo.card1}_${combo.card2}"
    }
}

enum class AppPage(val title: String, val navIndexLabel: String) {
    DECKS("Deck & Analisi", "1"),
    TABLE("Tavolo", "2"),
    SEARCH("Ricerca", "3"),
    COLLECTION("Collezione", "4"),
    SETTINGS("Impostazioni", "5")
}

enum class CollectionType {
    SET,
    CUSTOM
}

data class UserCollection(
    val id: String,
    val title: String,
    val type: CollectionType,
    val setCode: String? = null,
    val ownedCardIds: Set<String> = emptySet(),
    val targetCardIds: Set<String> = emptySet()
)

enum class BackgroundMode {
    ASSET_IMAGE,
    CLASSIC_GRADIENT,
    SCRYFALL_URL,
    DEVICE_IMAGE
}

enum class ClassicPalette(val label: String, val topColor: Color, val bottomColor: Color) {
    OBSIDIAN("Ossidiana Classico", Color(0xFF1E1E1E), Color(0xFF0F0F0F)),
    AZORIUS("Azorius Blu", Color(0xFF1A365D), Color(0xFF0D1B2A)),
    GOLGARI("Golgari Verde/Nero", Color(0xFF1E3A2F), Color(0xFF111815)),
    RAKDOS("Rakdos Rosso/Nero", Color(0xFF4A151B), Color(0xFF1A090B)),
    BOROS("Boros Oro/Rosso", Color(0xFF5A2A1A), Color(0xFF1F110B))
}

data class BackgroundSettings(
    val mode: BackgroundMode = BackgroundMode.ASSET_IMAGE,
    val assetImagePath: String = DEFAULT_ASSET_BG_PATH,
    val palette: ClassicPalette = ClassicPalette.OBSIDIAN,
    val scryfallUrl: String = DEFAULT_SCRYFALL_BG_URL,
    val deviceImageUri: String = ""
)

data class CommanderPlayerState(
    val id: Int,
    val name: String,
    val life: Int = INITIAL_COMMANDER_SCORE,
    val poisonCounters: Int = 0,
    val commanderCard: CardEntity? = null,
    val partnerCard: CardEntity? = null,
    val companionCard: CardEntity? = null,
    val commanderDamageFrom: Map<Int, Int> = emptyMap(),
    val partnerDamageFrom: Map<Int, Int> = emptyMap()
)

enum class CommanderSlot {
    MAIN,
    PARTNER
}

enum class CommanderSlotType {
    COMMANDER,
    PARTNER,
    COMPANION
}

enum class TableLayoutMode {
    LIST,
    GRID
}

private fun hasPartnerAbility(card: CardEntity?): Boolean {
    if (card == null) return false
    return card.typeLine.contains("Partner", ignoreCase = true) ||
        card.oracleText.contains("Partner", ignoreCase = true)
}

private fun isCommanderCandidate(card: CardEntity): Boolean {
    return card.typeLine.contains("Legendary", ignoreCase = true) ||
        card.typeLine.contains("Battle", ignoreCase = true)
}

private fun updatePlayerLife(
    players: List<CommanderPlayerState>,
    playerId: Int,
    delta: Int
): List<CommanderPlayerState> {
    return players.map { player ->
        if (player.id == playerId) player.copy(life = player.life + delta) else player
    }
}

private fun updatePlayerPoison(
    players: List<CommanderPlayerState>,
    playerId: Int,
    delta: Int
): List<CommanderPlayerState> {
    return players.map { player ->
        if (player.id == playerId) {
            player.copy(poisonCounters = (player.poisonCounters + delta).coerceAtLeast(0))
        } else {
            player
        }
    }
}

private fun setPlayerCommanderDamage(
    players: List<CommanderPlayerState>,
    targetPlayerId: Int,
    sourcePlayerId: Int,
    newDamage: Int,
    slot: CommanderSlot = CommanderSlot.MAIN
): List<CommanderPlayerState> {
    val clampedDamage = newDamage.coerceIn(0, MAX_COMMANDER_DAMAGE)
    return players.map { player ->
        if (player.id == targetPlayerId) {
            val previousMap = when (slot) {
                CommanderSlot.MAIN -> player.commanderDamageFrom
                CommanderSlot.PARTNER -> player.partnerDamageFrom
            }
            val previousDamage = previousMap[sourcePlayerId] ?: 0
            val delta = clampedDamage - previousDamage

            val updatedPlayer = when (slot) {
                CommanderSlot.MAIN -> player.copy(
                    life = (player.life - delta),
                    commanderDamageFrom = player.commanderDamageFrom + (sourcePlayerId to clampedDamage)
                )

                CommanderSlot.PARTNER -> player.copy(
                    life = (player.life - delta),
                    partnerDamageFrom = player.partnerDamageFrom + (sourcePlayerId to clampedDamage)
                )
            }
            updatedPlayer
        } else {
            player
        }
    }
}

private fun parsePriceValue(raw: String?): Double {
    if (raw.isNullOrBlank() || raw.equals("N/D", ignoreCase = true)) return 0.0
    val cleaned = raw
        .replace("€", "")
        .replace("$", "")
        .replace(",", ".")
        .trim()
    return cleaned.toDoubleOrNull() ?: 0.0
}

private fun extractDynamicPriceFromCard(card: CardEntity, vararg keys: String): String? {
    return try {
        val field = card.javaClass.declaredFields.firstOrNull { f ->
            keys.any { k -> f.name.equals(k, ignoreCase = true) }
        }
        if (field != null) {
            field.isAccessible = true
            val value = field.get(card)?.toString()?.trim()
            if (!value.isNullOrBlank() && !value.equals("N/D", ignoreCase = true) && value != "null") {
                value
            } else {
                null
            }
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}

private fun resolvePriceEur(card: CardEntity): String {
    val direct = card.priceEur.trim()
    if (direct.isNotBlank() && !direct.equals("N/D", ignoreCase = true) && parsePriceValue(direct) > 0.0) {
        return direct
    }
    return extractDynamicPriceFromCard(card, "priceEur", "eur", "price_eur") ?: "N/D"
}

private fun resolvePriceEurFoil(card: CardEntity): String {
    val direct = card.priceEurFoil.trim()
    if (direct.isNotBlank() && !direct.equals("N/D", ignoreCase = true) && parsePriceValue(direct) > 0.0) {
        return direct
    }
    return extractDynamicPriceFromCard(card, "priceEurFoil", "eurFoil", "eur_foil", "price_eur_foil") ?: "N/D"
}

private fun resolvePriceUsd(card: CardEntity): String {
    val direct = card.priceUsd.trim()
    if (direct.isNotBlank() && !direct.equals("N/D", ignoreCase = true) && parsePriceValue(direct) > 0.0) {
        return direct
    }
    return extractDynamicPriceFromCard(card, "priceUsd", "usd", "price_usd") ?: "N/D"
}

private fun bestEstimatedPriceEur(card: CardEntity): Double {
    val eur = parsePriceValue(resolvePriceEur(card))
    if (eur > 0.0) return eur
    val foilEur = parsePriceValue(resolvePriceEurFoil(card))
    if (foilEur > 0.0) return foilEur
    val usd = parsePriceValue(resolvePriceUsd(card))
    return usd
}

private fun formatEuroEstimate(amount: Double): String {
    return String.format(Locale.ITALY, "€%.2f", amount)
}

private fun formatCardPriceSummary(card: CardEntity?): String {
    if (card == null) return "Prezzo: N/D"
    val eur = resolvePriceEur(card)
    val eurFoil = resolvePriceEurFoil(card)
    val usd = resolvePriceUsd(card)
    val eurPart = if (eur != "N/D") "€$eur" else "€ N/D"
    val eurFoilPart = if (eurFoil != "N/D") "Foil €$eurFoil" else "Foil N/D"
    val usdPart = if (usd != "N/D") "$$usd" else "$ N/D"
    return "$eurPart • $eurFoilPart • $usdPart"
}

private fun extractCardSetCode(card: CardEntity): String {
    return try {
        val prop = card.javaClass.declaredFields.firstOrNull { field ->
            field.name.equals("setCode", ignoreCase = true) ||
                field.name.equals("set", ignoreCase = true) ||
                field.name.equals("setName", ignoreCase = true)
        }
        if (prop != null) {
            prop.isAccessible = true
            (prop.get(card) as? String)?.trim().orEmpty()
        } else {
            ""
        }
    } catch (_: Exception) {
        ""
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val rootView = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, windowInsets ->
            val bars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            windowInsets
        }

        val database = AppDatabase.getDatabase(this)
        val cardDao = database.cardDao()
        val importer = DataImporter(cardDao)

        setContent {
            MaterialTheme {
                val coroutineScope = rememberCoroutineScope()
                var syncJob by remember { mutableStateOf<Job?>(null) }
                var allCards by remember { mutableStateOf<List<CardEntity>>(emptyList()) }
                var onlineScryfallCardsCount by remember { mutableIntStateOf(0) }
                var onlineWorkerCombosCount by remember { mutableIntStateOf(0) }
                var isSyncingDb by remember { mutableStateOf(true) }
                var syncProgress by remember { mutableFloatStateOf(0.05f) }
                var syncStatusMessage by remember { mutableStateOf("Caricamento database locale...") }

                suspend fun reloadCardsFromDb(): List<CardEntity> {
                    val loaded = try {
                        sanitizeCardEntities(cardDao.getAllCards())
                    } catch (_: Exception) {
                        emptyList()
                    }
                    allCards = loaded
                    return loaded
                }

                suspend fun resolveMissingCardFromScryfall(cardName: String): CardEntity? {
                    return fetchScryfallAlternativeCard(cardName)?.also { _ ->
                        onlineScryfallCardsCount += 1
                        reloadCardsFromDb()
                    }
                }

                suspend fun importExplicitAssetChunks(
                    onChunkProgress: (Float, String) -> Unit
                ): Int {
                    val chunkPaths = buildExplicitAssetChunkPaths(
                        folderName = LOCAL_ASSETS_FOLDER,
                        count = TOTAL_ASSET_CHUNKS
                    )
                    var importedFiles = 0

                    return withContext(Dispatchers.IO) {
                        chunkPaths.forEachIndexed { idx, assetPath ->
                            val step = idx + 1
                            val ratio = step.toFloat() / chunkPaths.size.toFloat()
                            onChunkProgress(ratio, "Caricamento $assetPath ($step/${chunkPaths.size})...")
                            try {
                                assets.open(assetPath).use { stream ->
                                    importer.importStream(stream)
                                }
                                importedFiles++
                            } catch (_: FileNotFoundException) {
                                // File assente: prosegue con i chunk successivi
                            }
                        }
                        importedFiles
                    }
                }

                fun initializeLocalData(forceReimportAssets: Boolean = false) {
                    syncJob?.cancel()
                    syncJob = coroutineScope.launch {
                        isSyncingDb = true
                        syncProgress = 0.05f
                        syncStatusMessage = "Controllo database locale..."

                        try {
                            val existingCount = try {
                                cardDao.getCardCount()
                            } catch (_: Exception) {
                                0
                            }

                            if (forceReimportAssets || existingCount == 0) {
                                syncStatusMessage = "Importazione pacchetti carte locali..."
                                val importedChunks = importExplicitAssetChunks { progress, message ->
                                    syncProgress = (progress * 0.85f).coerceIn(0.05f, 0.85f)
                                    syncStatusMessage = message
                                }
                                if (importedChunks == 0) {
                                    importer.importAllChunksFromAssets(
                                        context = this@MainActivity,
                                        folderName = LOCAL_ASSETS_FOLDER
                                    ) { progress, message ->
                                        syncProgress = (progress * 0.85f).coerceIn(0.05f, 0.85f)
                                        syncStatusMessage = message
                                    }
                                }
                            } else {
                                syncProgress = 0.65f
                                syncStatusMessage = "Lettura carte dal database locale..."
                            }

                            syncProgress = 0.88f
                            syncStatusMessage = "Caricamento combo a 2 carte locali..."
                            ComboCatalog.loadOrderedComboLists(
                                context = this@MainActivity,
                                forceReload = forceReimportAssets
                            )

                            syncProgress = 0.95f
                            val cards = reloadCardsFromDb()
                            syncProgress = 1.0f
                            syncStatusMessage = "Database locale pronto (${cards.size} carte)"
                        } catch (e: Exception) {
                            reloadCardsFromDb()
                            syncProgress = 1.0f
                            syncStatusMessage = formatNetworkErrorMessage(e)
                        }

                        delay(300)
                        isSyncingDb = false
                    }
                }

                LaunchedEffect(Unit) {
                    initializeLocalData(forceReimportAssets = false)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    CommanderToolboxApp(
                        allCards = allCards,
                        onlineScryfallCardsCount = onlineScryfallCardsCount,
                        onlineWorkerCombosCount = onlineWorkerCombosCount,
                        onOnlineWorkerCombosUpdated = { newCount ->
                            onlineWorkerCombosCount = newCount
                        },
                        isSyncingDb = isSyncingDb,
                        syncProgress = syncProgress,
                        syncStatusMessage = syncStatusMessage,
                        onReloadLocalAssets = { initializeLocalData(forceReimportAssets = true) },
                        onForceSyncDatabase = { initializeLocalData(forceReimportAssets = true) },
                        onResolveMissingCard = ::resolveMissingCardFromScryfall
                    )
                }
            }
        }
    }
}

@Composable
fun CommanderToolboxApp(
    allCards: List<CardEntity>,
    onlineScryfallCardsCount: Int,
    onlineWorkerCombosCount: Int,
    onOnlineWorkerCombosUpdated: (Int) -> Unit,
    isSyncingDb: Boolean,
    syncProgress: Float,
    syncStatusMessage: String,
    onReloadLocalAssets: () -> Unit,
    onForceSyncDatabase: () -> Unit,
    onResolveMissingCard: suspend (String) -> CardEntity?
) {
    var currentPage by remember { mutableStateOf(AppPage.DECKS) }
    var savedDecks by remember { mutableStateOf<List<SavedDeck>>(emptyList()) }
    var selectedDeckId by remember { mutableStateOf<String?>(null) }
    var backgroundSettings by remember { mutableStateOf(BackgroundSettings()) }
    var collections by remember { mutableStateOf<List<UserCollection>>(emptyList()) }

    val selectedDeck = remember(savedDecks, selectedDeckId) {
        savedDecks.firstOrNull { it.id == selectedDeckId }
    }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            NavigationBar {
                AppPage.entries.forEach { page ->
                    NavigationBarItem(
                        selected = currentPage == page,
                        onClick = { currentPage = page },
                        label = {
                            Text(
                                text = page.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        icon = { Text(page.navIndexLabel) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AppBackgroundLayer(settings = backgroundSettings)

            Column(modifier = Modifier.fillMaxSize()) {
                if (isSyncingDb) {
                    DatabaseSyncBanner(
                        message = syncStatusMessage,
                        progress = syncProgress
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentPage) {
                        AppPage.DECKS -> DecksAndAnalysisPage(
                            allCards = allCards,
                            savedDecks = savedDecks,
                            onAddDeck = { newDeck -> savedDecks = listOf(newDeck) + savedDecks },
                            onDeleteDeck = { deckId ->
                                savedDecks = savedDecks.filterNot { it.id == deckId }
                                if (selectedDeckId == deckId) {
                                    selectedDeckId = null
                                }
                            },
                            onOpenDeck = { deck -> selectedDeckId = deck.id },
                            onResolveMissingCard = onResolveMissingCard,
                            onOnlineWorkerCombosUpdated = onOnlineWorkerCombosUpdated
                        )

                        AppPage.TABLE -> TableCombatPage(allCards = allCards)

                        AppPage.SEARCH -> SingleCardSearchPage(
                            allCards = allCards,
                            onResolveMissingCard = onResolveMissingCard
                        )

                        AppPage.COLLECTION -> CollectionPage(
                            allCards = allCards,
                            collections = collections,
                            onUpdateCollections = { collections = it }
                        )

                        AppPage.SETTINGS -> SettingsPage(
                            backgroundSettings = backgroundSettings,
                            localScryfallCardsCount = allCards.size,
                            onlineScryfallCardsCount = onlineScryfallCardsCount,
                            onlineWorkerCombosCount = onlineWorkerCombosCount,
                            onUpdateBackground = { backgroundSettings = it },
                            onReloadLocalAssets = onReloadLocalAssets,
                            onSyncDatabase = onForceSyncDatabase
                        )
                    }
                }
            }

            selectedDeck?.let { deck ->
                DeckDetailDialog(
                    deck = deck,
                    onOnlineWorkerCombosUpdated = onOnlineWorkerCombosUpdated,
                    onDismiss = { selectedDeckId = null },
                    onDelete = {
                        savedDecks = savedDecks.filterNot { it.id == deck.id }
                        selectedDeckId = null
                    }
                )
            }
        }
    }
}

@Composable
private fun DeckEvaluationCard(evaluation: DeckEvaluation) {
    val plFormatted = String.format(Locale.ITALIAN, "%.1f", evaluation.powerLevel)
    val sb = evaluation.spellbookEstimate
    val sbBracketLabel = sb?.estimatedBracket?.let { "Bracket $it" }
        ?: sb?.rawLabel?.takeIf { it.isNotBlank() }
        ?: "N/D"

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Valutazioni Deck",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = "Power Level: $plFormatted/10",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = "1. Bracket Locale: Bracket ${evaluation.localBracket}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = evaluation.localBracketReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = "2. Commander Spellbook: $sbBracketLabel",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (sb == null) {
                        Text(
                            text = "Stima non disponibile o richiesta non completata.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        if (sb.reason.isNotBlank()) {
                            Text(
                                text = sb.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (sb.comboTitles.isNotEmpty()) {
                            Text(
                                text = "Combo Spellbook (${sb.comboTitles.size}): ${sb.comboTitles.joinToString(", ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (evaluation.gameChangersCount > 0) {
                Text(
                    text = "Game Changers rilevati: ${evaluation.gameChangersCount}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            Text(
                text = "Power Level: ${evaluation.powerLevelReason}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CollectionPage(
    allCards: List<CardEntity>,
    collections: List<UserCollection>,
    onUpdateCollections: (List<UserCollection>) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var activeCollectionId by remember { mutableStateOf<String?>(null) }

    val activeCollection = remember(collections, activeCollectionId) {
        collections.firstOrNull { it.id == activeCollectionId }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Collezione",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Button(onClick = { showCreateDialog = true }) {
                Text("Nuova Raccolta")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (collections.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Nessuna raccolta creata",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Crea una raccolta per set o una raccolta libera con titolo personalizzato per tracciare carte possedute, mancanti e valore stimato.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(collections, key = { it.id }) { col ->
                    val poolCards = remember(allCards, col) {
                        filterCardsForCollection(allCards, col)
                    }
                    val totalPoolCount = poolCards.size
                    val ownedCount = poolCards.count { it.id in col.ownedCardIds }
                    val missingCount = (totalPoolCount - ownedCount).coerceAtLeast(0)
                    val ownedValue = poolCards
                        .filter { it.id in col.ownedCardIds }
                        .sumOf { bestEstimatedPriceEur(it) }
                    val missingValue = poolCards
                        .filter { it.id !in col.ownedCardIds }
                        .sumOf { bestEstimatedPriceEur(it) }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { activeCollectionId = col.id },
                                onLongClick = {
                                    onUpdateCollections(collections.filterNot { it.id == col.id })
                                    if (activeCollectionId == col.id) activeCollectionId = null
                                }
                            )
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = col.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (col.type == CollectionType.SET) {
                                            "Raccolta Set (${col.setCode ?: "Tutti"})"
                                        } else {
                                            "Raccolta Libera"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        onUpdateCollections(collections.filterNot { it.id == col.id })
                                        if (activeCollectionId == col.id) activeCollectionId = null
                                    }
                                ) {
                                    Text("Elimina")
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Possedute: $ownedCount/$totalPoolCount  •  Mancanti: $missingCount",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Valore stimato possedute: ~${formatEuroEstimate(ownedValue)}  •  Mancanti: ~${formatEuroEstimate(missingValue)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateCollectionDialog(
            allCards = allCards,
            onDismiss = { showCreateDialog = false },
            onCreate = { created ->
                onUpdateCollections(listOf(created) + collections)
                showCreateDialog = false
                activeCollectionId = created.id
            }
        )
    }

    activeCollection?.let { current ->
        CollectionTrackerDialog(
            collection = current,
            allCards = allCards,
            onDismiss = { activeCollectionId = null },
            onSaveCollection = { updated ->
                onUpdateCollections(
                    collections.map { if (it.id == updated.id) updated else it }
                )
            }
        )
    }
}

private fun filterCardsForCollection(
    allCards: List<CardEntity>,
    collection: UserCollection
): List<CardEntity> {
    if (collection.type == CollectionType.SET && !collection.setCode.isNullOrBlank()) {
        val code = collection.setCode.trim()
        val matchedBySet = allCards.filter { extractCardSetCode(it).equals(code, ignoreCase = true) }
        if (matchedBySet.isNotEmpty()) return matchedBySet
    }
    if (collection.targetCardIds.isNotEmpty()) {
        return allCards.filter { it.id in collection.targetCardIds || it.id in collection.ownedCardIds }
    }
    return allCards
}

@Composable
private fun CreateCollectionDialog(
    allCards: List<CardEntity>,
    onDismiss: () -> Unit,
    onCreate: (UserCollection) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(CollectionType.CUSTOM) }
    var setCodeInput by remember { mutableStateOf("") }
    var cardSearch by remember { mutableStateOf("") }
    var selectedCardIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val availableSetCodes = remember(allCards) {
        allCards.mapNotNull { card ->
            val sc = extractCardSetCode(card)
            if (sc.isNotBlank()) sc else null
        }.distinct().sorted()
    }

    val searchMatches = remember(allCards, cardSearch) {
        if (cardSearch.trim().length < 2) emptyList()
        else allCards.filter { it.name.contains(cardSearch.trim(), ignoreCase = true) }.take(25)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Nuova Raccolta",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Titolo raccolta") },
                    placeholder = { Text("Es. Fetchlands, Phyrexia, Carte Preferite") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedType == CollectionType.CUSTOM,
                        onClick = { selectedType = CollectionType.CUSTOM },
                        label = { Text("Raccolta Libera") }
                    )
                    FilterChip(
                        selected = selectedType == CollectionType.SET,
                        onClick = { selectedType = CollectionType.SET },
                        label = { Text("Per Set") }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (selectedType == CollectionType.SET) {
                    OutlinedTextField(
                        value = setCodeInput,
                        onValueChange = { setCodeInput = it },
                        label = { Text("Codice o nome Set") },
                        placeholder = { Text("Es. MH3, CMM, ONE") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (availableSetCodes.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Set rilevati nel DB: ${availableSetCodes.take(8).joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = cardSearch,
                        onValueChange = { cardSearch = it },
                        label = { Text("Aggiungi carte alla lista") },
                        placeholder = { Text("Cerca almeno 2 lettere...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Carte selezionate nella lista: ${selectedCardIds.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    if (searchMatches.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier
                                .height(150.dp)
                                .padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(searchMatches, key = { it.id }) { card ->
                                val isChecked = card.id in selectedCardIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedCardIds = if (isChecked) {
                                                selectedCardIds - card.id
                                            } else {
                                                selectedCardIds + card.id
                                            }
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedCardIds = if (checked) {
                                                selectedCardIds + card.id
                                            } else {
                                                selectedCardIds - card.id
                                            }
                                        }
                                    )
                                    Text(
                                        text = card.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Annulla") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val cleanSet = setCodeInput.trim()
                            val finalTitle = title.trim().ifEmpty {
                                if (selectedType == CollectionType.SET && cleanSet.isNotEmpty()) {
                                    "Set $cleanSet"
                                } else {
                                    "Raccolta Libera"
                                }
                            }
                            onCreate(
                                UserCollection(
                                    id = UUID.randomUUID().toString(),
                                    title = finalTitle,
                                    type = selectedType,
                                    setCode = if (selectedType == CollectionType.SET) cleanSet else null,
                                    ownedCardIds = emptySet(),
                                    targetCardIds = if (selectedType == CollectionType.CUSTOM) selectedCardIds else emptySet()
                                )
                            )
                        }
                    ) {
                        Text("Crea")
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionTrackerDialog(
    collection: UserCollection,
    allCards: List<CardEntity>,
    onDismiss: () -> Unit,
    onSaveCollection: (UserCollection) -> Unit
) {
    var ownedIds by remember(collection) { mutableStateOf(collection.ownedCardIds) }
    var targetIds by remember(collection) { mutableStateOf(collection.targetCardIds) }
    var filterTab by remember { mutableStateOf("TUTTE") }
    var query by remember { mutableStateOf("") }
    var inspectedCard by remember { mutableStateOf<CardEntity?>(null) }

    val baseCards = remember(allCards, collection, targetIds) {
        val tempCol = collection.copy(targetCardIds = targetIds)
        filterCardsForCollection(allCards, tempCol)
    }

    val displayedCards = remember(baseCards, ownedIds, filterTab, query) {
        baseCards.filter { card ->
            val matchesQuery = query.isBlank() || card.name.contains(query.trim(), ignoreCase = true)
            val isOwned = card.id in ownedIds
            val matchesFilter = when (filterTab) {
                "POSSEDUTE" -> isOwned
                "MANCANTI" -> !isOwned
                else -> true
            }
            matchesQuery && matchesFilter
        }.take(80)
    }

    val ownedTotalPrice = remember(baseCards, ownedIds) {
        baseCards.filter { it.id in ownedIds }.sumOf { bestEstimatedPriceEur(it) }
    }
    val missingTotalPrice = remember(baseCards, ownedIds) {
        baseCards.filter { it.id !in ownedIds }.sumOf { bestEstimatedPriceEur(it) }
    }
    val totalPoolPrice = remember(baseCards) {
        baseCards.sumOf { bestEstimatedPriceEur(it) }
    }

    val ownedCount = baseCards.count { it.id in ownedIds }
    val missingCount = (baseCards.size - ownedCount).coerceAtLeast(0)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = collection.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Possedute: $ownedCount  •  Mancanti: $missingCount  •  Totale: ${baseCards.size}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Prezzo stimato possedute: ~${formatEuroEstimate(ownedTotalPrice)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Prezzo stimato mancanti: ~${formatEuroEstimate(missingTotalPrice)}  (Lista completa: ~${formatEuroEstimate(totalPoolPrice)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = filterTab == "TUTTE",
                        onClick = { filterTab = "TUTTE" },
                        label = { Text("Tutte") }
                    )
                    FilterChip(
                        selected = filterTab == "POSSEDUTE",
                        onClick = { filterTab = "POSSEDUTE" },
                        label = { Text("Possedute ($ownedCount)") }
                    )
                    FilterChip(
                        selected = filterTab == "MANCANTI",
                        onClick = { filterTab = "MANCANTI" },
                        label = { Text("Mancanti ($missingCount)") }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filtra per nome") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(displayedCards, key = { it.id }) { card ->
                        val isOwned = card.id in ownedIds
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isOwned) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isOwned,
                                    onCheckedChange = { checked ->
                                        ownedIds = if (checked) ownedIds + card.id else ownedIds - card.id
                                        if (checked && collection.type == CollectionType.CUSTOM) {
                                            targetIds = targetIds + card.id
                                        }
                                    }
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { inspectedCard = card }
                                ) {
                                    Text(
                                        text = card.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isOwned) {
                                            "Posseduta • ~${formatEuroEstimate(bestEstimatedPriceEur(card))}"
                                        } else {
                                            "Mancante • ~${formatEuroEstimate(bestEstimatedPriceEur(card))}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isOwned) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Chiudi") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onSaveCollection(
                                collection.copy(
                                    ownedCardIds = ownedIds,
                                    targetCardIds = targetIds
                                )
                            )
                            onDismiss()
                        }
                    ) {
                        Text("Salva")
                    }
                }
            }
        }
    }

    inspectedCard?.let { card ->
        CardEntityArtworkDialog(
            card = card,
            onDismiss = { inspectedCard = null }
        )
    }
}

@Composable
private fun DatabaseSyncBanner(
    message: String,
    progress: Float
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val percentage = (clampedProgress * 100).toInt()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "$message ($percentage%)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { clampedProgress },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun AppBackgroundLayer(settings: BackgroundSettings) {
    when (settings.mode) {
        BackgroundMode.ASSET_IMAGE -> {
            if (settings.assetImagePath.isNotBlank()) {
                AssetPathImage(
                    assetPath = settings.assetImagePath,
                    contentDescription = "Sfondo predefinito",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
            )
        }

        BackgroundMode.CLASSIC_GRADIENT -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(settings.palette.topColor, settings.palette.bottomColor)
                        )
                    )
            )
        }

        BackgroundMode.SCRYFALL_URL -> {
            if (settings.scryfallUrl.isNotBlank()) {
                NativeAsyncImage(
                    imageUrl = settings.scryfallUrl,
                    contentDescription = "Sfondo Scryfall",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
            )
        }

        BackgroundMode.DEVICE_IMAGE -> {
            if (settings.deviceImageUri.isNotBlank()) {
                DeviceUriImage(
                    uriString = settings.deviceImageUri,
                    contentDescription = "Sfondo dispositivo",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
            )
        }
    }
}

@Composable
private fun AssetPathImage(
    assetPath: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val context = LocalContext.current
    var imageBitmap by remember(assetPath) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(assetPath) {
        if (assetPath.isBlank()) {
            imageBitmap = null
            return@LaunchedEffect
        }
        imageBitmap = withContext(Dispatchers.IO) {
            try {
                context.assets.open(assetPath).use { inputStream ->
                    val bytes = inputStream.readBytes()
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    imageBitmap?.let {
        Image(
            bitmap = it,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DecksAndAnalysisPage(
    allCards: List<CardEntity>,
    savedDecks: List<SavedDeck>,
    onAddDeck: (SavedDeck) -> Unit,
    onDeleteDeck: (String) -> Unit,
    onOpenDeck: (SavedDeck) -> Unit,
    onResolveMissingCard: suspend (String) -> CardEntity?,
    onOnlineWorkerCombosUpdated: (Int) -> Unit
) {
    var showImportDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "I Miei Deck",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Button(onClick = { showImportDialog = true }) {
                Text("Importa Decklist")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (savedDecks.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Nessun deck salvato",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Premi \"Importa Decklist\", incolla la lista o un link deck e premi \"Analizza\" per aggiungere un deck.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(savedDecks, key = { it.id }) { deck ->
                    val cardCount = deck.entries.sumOf { it.quantity }
                    val issueCount = deck.entries.count { it.status != EntryStatus.VALID_COMMANDER }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onOpenDeck(deck) },
                                onLongClick = { onDeleteDeck(deck.id) }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = deck.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Carte: $cardCount",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (issueCount > 0) {
                                    Text(
                                        text = "Segnalazioni: $issueCount carte da controllare",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFD32F2F),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            TextButton(onClick = { onDeleteDeck(deck.id) }) {
                                Text("Elimina")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        DecklistImportAndSaveDialog(
            allCards = allCards,
            onDismiss = { showImportDialog = false },
            onSaveDeck = { deck ->
                onAddDeck(deck)
                showImportDialog = false
            },
            onResolveMissingCard = onResolveMissingCard,
            onOnlineWorkerCombosUpdated = onOnlineWorkerCombosUpdated
        )
    }
}

@Composable
private fun DeckEntryRow(entry: ParsedDeckEntry) {
    val (titleColor, subtitleColor) = when (entry.status) {
        EntryStatus.VALID_COMMANDER -> MaterialTheme.colorScheme.onSurface to MaterialTheme.colorScheme.onSurfaceVariant
        EntryStatus.ILLEGAL_COMMANDER -> Color(0xFFD32F2F) to Color(0xFFD32F2F)
        EntryStatus.ERROR_CARD -> Color(0xFFD32F2F) to Color(0xFFD32F2F)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "${entry.quantity}x ${entry.cardName}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (entry.status == EntryStatus.VALID_COMMANDER) FontWeight.Normal else FontWeight.Bold,
            color = titleColor
        )
        Text(
            text = entry.statusMessage,
            style = MaterialTheme.typography.labelSmall,
            color = subtitleColor
        )
    }
}

@Composable
private fun DecklistImportAndSaveDialog(
    allCards: List<CardEntity>,
    onDismiss: () -> Unit,
    onSaveDeck: (SavedDeck) -> Unit,
    onResolveMissingCard: suspend (String) -> CardEntity?,
    onOnlineWorkerCombosUpdated: (Int) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var deckName by remember { mutableStateOf("") }
    var moxfieldUrlInput by remember { mutableStateOf("") }
    var decklistInput by remember { mutableStateOf("") }
    var parsedEntries by remember { mutableStateOf<List<ParsedDeckEntry>>(emptyList()) }
    var hasAnalyzed by remember { mutableStateOf(false) }
    var isFetchingMoxfield by remember { mutableStateOf(false) }
    var moxfieldError by remember { mutableStateOf<String?>(null) }
    var isResolvingMissingCards by remember { mutableStateOf(false) }
    var resolvedAlternativesDone by remember { mutableStateOf(false) }
    var isFetchingCombos by remember { mutableStateOf(false) }
    var detectedCombos by remember { mutableStateOf<List<CardCombo>>(emptyList()) }
    var spellbookEstimate by remember { mutableStateOf<SpellbookBracketEstimate?>(null) }

    LaunchedEffect(hasAnalyzed, parsedEntries, resolvedAlternativesDone) {
        if (!hasAnalyzed || parsedEntries.isEmpty()) {
            isFetchingCombos = false
            detectedCombos = emptyList()
            spellbookEstimate = null
            return@LaunchedEffect
        }

        val missingEntries = parsedEntries.filter { it.status == EntryStatus.ERROR_CARD && it.matchedCard == null }
        if (missingEntries.isNotEmpty() && !resolvedAlternativesDone && !isResolvingMissingCards) {
            isResolvingMissingCards = true
            val resolvedList = resolveEntriesWithScryfallAlternatives(
                entries = parsedEntries,
                allCards = allCards
            ) { missingName ->
                onResolveMissingCard(missingName)
            }
            isResolvingMissingCards = false
            resolvedAlternativesDone = true
            parsedEntries = resolvedList
            return@LaunchedEffect
        }

        isFetchingCombos = true
        val cardNames = extractComboLookupCardNames(parsedEntries)
        val localCombos = ComboCatalog.findTwoCardCombos(context, cardNames)
        val onlineCombos = ComboCatalog.findOnlineCombosViaWorker(
            cardNames = cardNames,
            workerUrl = DataImporter.DEFAULT_WORKER_PROXY_URL
        ).getOrDefault(emptyList())

        onOnlineWorkerCombosUpdated(onlineCombos.size)

        detectedCombos = (localCombos + onlineCombos).distinctBy { combo ->
            combo.id.ifBlank { "${combo.card1.lowercase(Locale.ROOT)}|${combo.card2.lowercase(Locale.ROOT)}" }
        }
        spellbookEstimate = fetchSpellbookBracketEstimate(entries = parsedEntries)
        isFetchingCombos = false
    }

    val deckEvaluation = remember(
        hasAnalyzed,
        parsedEntries,
        detectedCombos,
        spellbookEstimate,
        isResolvingMissingCards,
        isFetchingCombos
    ) {
        if (!hasAnalyzed || parsedEntries.isEmpty() || isResolvingMissingCards || isFetchingCombos) {
            null
        } else {
            val gameChangerEntries = findGameChangersInEntries(parsedEntries)
            val gameChangerNames = gameChangerEntries
                .map { it.matchedCard?.name ?: it.cardName }
                .toSet()
            evaluateDeck(
                entries = parsedEntries,
                detectedCombos = detectedCombos,
                gameChangerCardNames = gameChangerNames,
                spellbookEstimate = spellbookEstimate
            )
        }
    }

    fun runAnalysis(rawText: String) {
        val entries = parseDecklistText(rawText, allCards)
        parsedEntries = entries
        resolvedAlternativesDone = false
        spellbookEstimate = null
        hasAnalyzed = true
    }

    val isBusy = isFetchingMoxfield || isFetchingCombos || isResolvingMissingCards

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(12.dp)) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text("Importa & Analizza Decklist", style = MaterialTheme.typography.titleMedium)
                }

                item {
                    OutlinedTextField(
                        value = deckName,
                        onValueChange = { deckName = it },
                        label = { Text("Nome Deck (opzionale)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    OutlinedTextField(
                        value = moxfieldUrlInput,
                        onValueChange = {
                            moxfieldUrlInput = it
                            moxfieldError = null
                        },
                        label = { Text("Link Deck (Moxfield / Archidekt / TappedOut)") },
                        placeholder = { Text("https://moxfield.com/decks/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        enabled = !isBusy && moxfieldUrlInput.isNotBlank(),
                        onClick = {
                            isFetchingMoxfield = true
                            moxfieldError = null
                            coroutineScope.launch {
                                val result = DeckImporterRegistry.importFromUrl(moxfieldUrlInput)
                                isFetchingMoxfield = false
                                result.fold(
                                    onSuccess = { imported ->
                                        if (deckName.isBlank() && !imported.deckName.isNullOrBlank()) {
                                            deckName = imported.deckName
                                        }
                                        decklistInput = imported.decklistText
                                        runAnalysis(imported.decklistText)
                                    },
                                    onFailure = { err ->
                                        moxfieldError = formatNetworkErrorMessage(err)
                                    }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isFetchingMoxfield) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Importando deck...")
                        } else {
                            Text("Importa da Link")
                        }
                    }

                    moxfieldError?.let { errMsg ->
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD32F2F)
                        )
                    }
                }

                item {
                    OutlinedTextField(
                        value = decklistInput,
                        onValueChange = {
                            decklistInput = it
                            hasAnalyzed = false
                            resolvedAlternativesDone = false
                        },
                        label = { Text("Oppure incolla la decklist") },
                        placeholder = { Text("1 Sol Ring\n1 Command Tower") },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    Button(
                        enabled = !isBusy,
                        onClick = { runAnalysis(decklistInput) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isResolvingMissingCards || isFetchingCombos) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (isResolvingMissingCards) {
                                    "Recupero nomi alternativi da Scryfall..."
                                } else {
                                    "Analizzando bracket e power level..."
                                }
                            )
                        } else {
                            Text("Analizza")
                        }
                    }
                }

                if (hasAnalyzed) {
                    val totalCards = parsedEntries.sumOf { it.quantity }
                    val validCount = parsedEntries.count { it.status == EntryStatus.VALID_COMMANDER }
                    val illegalCount = parsedEntries.count { it.status == EntryStatus.ILLEGAL_COMMANDER }
                    val errorCount = parsedEntries.count { it.status == EntryStatus.ERROR_CARD }

                    item {
                        Text(
                            text = "Carte: $totalCards | Valide: $validCount | Non adatte: $illegalCount | Errate: $errorCount",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )

                        deckEvaluation?.let { eval ->
                            Spacer(modifier = Modifier.height(6.dp))
                            DeckEvaluationCard(evaluation = eval)
                        }

                        if (isResolvingMissingCards) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Ricerca nomi alternativi su Scryfall...",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else if (isFetchingCombos) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Recupero dati per stima bracket e power level...",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else if (detectedCombos.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "Combo rilevate (${detectedCombos.size}):",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    detectedCombos.forEach { combo ->
                                        Text(
                                            text = "• ${combo.name}: ${combo.card1} + ${combo.card2}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        if (combo.explanation.isNotBlank()) {
                                            Text(
                                                text = combo.explanation,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Nessuna combo rilevata tra le carte della lista.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    items(parsedEntries) { entry ->
                        DeckEntryRow(entry = entry)
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismiss) { Text("Annulla") }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            enabled = hasAnalyzed && parsedEntries.isNotEmpty() && !isBusy,
                            onClick = {
                                val finalTitle = deckName.trim().ifEmpty {
                                    parsedEntries.firstOrNull()?.cardName?.let { "Deck $it" } ?: "Nuovo Deck"
                                }
                                onSaveDeck(
                                    SavedDeck(
                                        id = UUID.randomUUID().toString(),
                                        name = finalTitle,
                                        entries = parsedEntries
                                    )
                                )
                            }
                        ) {
                            Text("Salva Deck")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardEntityArtworkDialog(
    card: CardEntity,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val imageUrl = card.imageUrl
    var rulings by remember(card.id) { mutableStateOf<List<CardRulingItem>>(emptyList()) }
    var isLoadingRulings by remember(card.id) { mutableStateOf(true) }
    var rulingsError by remember(card.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(card.id, card.name) {
        isLoadingRulings = true
        rulingsError = null

        val offlineList = RulingsCatalog.getRulingsForCard(context, card.name)
        if (offlineList != null && offlineList.isNotEmpty()) {
            rulings = offlineList.map { item ->
                CardRulingItem(
                    source = item.source,
                    publishedAt = item.publishedAt,
                    comment = item.comment
                )
            }
            isLoadingRulings = false
            return@LaunchedEffect
        }

        val result = fetchCardRulingsFromScryfall(card)
        isLoadingRulings = false
        result.fold(
            onSuccess = { loaded -> rulings = loaded },
            onFailure = { err ->
                if (offlineList != null) {
                    rulings = emptyList()
                } else {
                    rulingsError = formatNetworkErrorMessage(err)
                }
            }
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = card.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (card.typeLine.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = card.typeLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (imageUrl.isNotBlank()) {
                    NativeAsyncImage(
                        imageUrl = imageUrl,
                        contentDescription = card.name,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp, max = 380.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Grafica non disponibile per questa carta",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = formatCardPriceSummary(card),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Descrizione (Oracle Text)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = card.oracleText.ifBlank { "Descrizione non disponibile." },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Ruling Ufficiali",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        when {
                            isLoadingRulings -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Caricamento ruling...",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }

                            rulingsError != null -> {
                                Text(
                                    text = rulingsError ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFD32F2F)
                                )
                            }

                            rulings.isEmpty() -> {
                                Text(
                                    text = "Nessun ruling ufficiale presente per questa carta.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            else -> {
                                rulings.forEach { ruling ->
                                    val meta = listOfNotNull(
                                        ruling.publishedAt.takeIf { it.isNotBlank() },
                                        ruling.source.takeIf { it.isNotBlank() }
                                    ).joinToString(" • ")
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = ruling.comment,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Chiudi")
                }
            }
        }
    }
}

@Composable
private fun CardArtworkDialog(
    entry: ParsedDeckEntry,
    onDismiss: () -> Unit
) {
    val card = entry.matchedCard
    if (card != null) {
        CardEntityArtworkDialog(card = card, onDismiss = onDismiss)
    } else {
        Dialog(onDismissRequest = onDismiss) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = entry.cardName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Carta non trovata nel database.")
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Chiudi")
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleCardSearchPage(
    allCards: List<CardEntity>,
    onResolveMissingCard: suspend (String) -> CardEntity?
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var includeTwoCardCombos by remember { mutableStateOf(true) }
    var selectedCard by remember { mutableStateOf<CardEntity?>(null) }
    var allCombos by remember { mutableStateOf<List<CardCombo>>(emptyList()) }
    var isSearchingScryfall by remember { mutableStateOf(false) }
    var scryfallFallbackCard by remember { mutableStateOf<CardEntity?>(null) }

    LaunchedEffect(context) {
        allCombos = withContext(Dispatchers.IO) {
            try {
                ComboCatalog.loadAllCombos(context = context, forceReload = false)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    val filteredCards = remember(allCards, searchQuery) {
        val cleanQuery = searchQuery.trim()
        if (cleanQuery.length < 2) {
            emptyList()
        } else {
            val normQuery = normalizeCardNameForMatch(cleanQuery)
            allCards.filter {
                normalizeCardNameForMatch(it.name).contains(normQuery)
            }.take(20)
        }
    }

    LaunchedEffect(searchQuery, filteredCards) {
        val q = searchQuery.trim()
        scryfallFallbackCard = null
        if (q.length >= 3 && filteredCards.isEmpty()) {
            delay(450)
            isSearchingScryfall = true
            val found = onResolveMissingCard(q)
            isSearchingScryfall = false
            scryfallFallbackCard = found
        } else {
            isSearchingScryfall = false
        }
    }

    val effectiveCards = remember(filteredCards, scryfallFallbackCard) {
        if (filteredCards.isNotEmpty()) filteredCards else listOfNotNull(scryfallFallbackCard)
    }

    val searchItems = remember(effectiveCards, allCombos, includeTwoCardCombos) {
        if (effectiveCards.isEmpty()) {
            emptyList()
        } else {
            val items = mutableListOf<SearchListItem>()
            effectiveCards.forEach { card ->
                items.add(SearchListItem.CardItem(card))
                if (includeTwoCardCombos && allCombos.isNotEmpty()) {
                    val cardKeys = expandCardLookupVariants(card.name)
                        .map { normalizeCardNameForMatch(it) }
                        .toSet()
                    val matchingCombos = allCombos.filter { combo ->
                        comboInvolvesCard(combo, card.name)
                    }.distinctBy { combo ->
                        combo.id.ifBlank {
                            "${normalizeCardNameForMatch(combo.card1)}|${normalizeCardNameForMatch(combo.card2)}"
                        }
                    }

                    matchingCombos.forEach { combo ->
                        val c1Norm = normalizeCardNameForMatch(combo.card1)
                        val c2Norm = normalizeCardNameForMatch(combo.card2)
                        val partner = when {
                            c1Norm in cardKeys && c2Norm !in cardKeys -> combo.card2
                            c2Norm in cardKeys && c1Norm !in cardKeys -> combo.card1
                            c1Norm == c2Norm -> combo.card2
                            else -> combo.card2
                        }
                        items.add(
                            SearchListItem.ComboItem(
                                anchorCard = card,
                                combo = combo,
                                partnerCardName = partner
                            )
                        )
                    }
                }
            }
            items
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "Ricerca Carte & Combo",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text("Nome della carta") },
            placeholder = { Text("Es. Thassa's Oracle o nome alternativo") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = includeTwoCardCombos,
                onClick = { includeTwoCardCombos = !includeTwoCardCombos },
                label = {
                    Text(
                        if (includeTwoCardCombos) {
                            "Combo a 2 carte: Attive (${allCombos.size})"
                        } else {
                            "Combo a 2 carte: Disattivate"
                        }
                    )
                }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (searchQuery.trim().length < 2) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Inserisci almeno 2 caratteri per cercare carta e combo collegate...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (isSearchingScryfall) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Ricerca nome alternativo su Scryfall...",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else if (searchItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Nessuna carta trovata",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(searchItems, key = { it.key }) { item ->
                    when (item) {
                        is SearchListItem.CardItem -> {
                            val card = item.card
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedCard = card }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = card.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (card.typeLine.isNotBlank()) {
                                            Text(
                                                text = card.typeLine,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (card.oracleText.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = card.oracleText,
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Dettagli →",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        is SearchListItem.ComboItem -> {
                            val combo = item.combo
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedCard = item.anchorCard }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "COMBO 2 CARTE: ${item.anchorCard.name} + ${item.partnerCardName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    if (combo.name.isNotBlank()) {
                                        Text(
                                            text = combo.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    if (combo.explanation.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = combo.explanation,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedCard?.let { card ->
        CardEntityArtworkDialog(
            card = card,
            onDismiss = { selectedCard = null }
        )
    }
}

@Composable
private fun DeckDetailDialog(
    deck: SavedDeck,
    onOnlineWorkerCombosUpdated: (Int) -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val totalCards = deck.entries.sumOf { it.quantity }
    var detectedCombos by remember(deck.entries) { mutableStateOf<List<CardCombo>>(emptyList()) }
    var spellbookEstimate by remember(deck.entries) { mutableStateOf<SpellbookBracketEstimate?>(null) }
    var isFetching by remember { mutableStateOf(false) }
    var inspectedEntry by remember { mutableStateOf<ParsedDeckEntry?>(null) }

    LaunchedEffect(deck.entries) {
        isFetching = true
        val cardNames = extractComboLookupCardNames(deck.entries)
        val localCombos = ComboCatalog.findTwoCardCombos(context, cardNames)
        val onlineCombos = ComboCatalog.findOnlineCombosViaWorker(
            cardNames = cardNames,
            workerUrl = DataImporter.DEFAULT_WORKER_PROXY_URL
        ).getOrDefault(emptyList())

        onOnlineWorkerCombosUpdated(onlineCombos.size)

        detectedCombos = (localCombos + onlineCombos).distinctBy { combo ->
            combo.id.ifBlank { "${combo.card1.lowercase(Locale.ROOT)}|${combo.card2.lowercase(Locale.ROOT)}" }
        }
        spellbookEstimate = fetchSpellbookBracketEstimate(entries = deck.entries)
        isFetching = false
    }

    val deckEvaluation = remember(deck.entries, detectedCombos, spellbookEstimate, isFetching) {
        if (isFetching) {
            null
        } else {
            val gameChangerEntries = findGameChangersInEntries(deck.entries)
            val gameChangerNames = gameChangerEntries
                .map { it.matchedCard?.name ?: it.cardName }
                .toSet()
            evaluateDeck(
                entries = deck.entries,
                detectedCombos = detectedCombos,
                gameChangerCardNames = gameChangerNames,
                spellbookEstimate = spellbookEstimate
            )
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = deck.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Carte totali: $totalCards",
                    style = MaterialTheme.typography.bodyMedium
                )

                deckEvaluation?.let { eval ->
                    Spacer(modifier = Modifier.height(8.dp))
                    DeckEvaluationCard(evaluation = eval)
                }

                if (isFetching) {
                    Spacer(modifier = Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                } else if (detectedCombos.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                text = "Combo Rilevate (${detectedCombos.size}):",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                            detectedCombos.forEach { combo ->
                                Text(
                                    text = "${combo.name} (${combo.card1} + ${combo.card2})",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (combo.explanation.isNotBlank()) {
                                    Text(
                                        text = combo.explanation,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Nessuna combo rilevata in questo deck.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Carte del mazzo (tocca una carta per vedere la grafica):",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier.height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(deck.entries) { entry ->
                        val card = entry.matchedCard
                        val cardTypeLine = card?.typeLine.orEmpty()
                        val eur = card?.let { resolvePriceEur(it) } ?: "N/D"
                        val eurFoil = card?.let { resolvePriceEurFoil(it) } ?: "N/D"
                        val usd = card?.let { resolvePriceUsd(it) } ?: "N/D"

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { inspectedEntry = entry },
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.quantity}x ${entry.cardName}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (cardTypeLine.isNotBlank()) {
                                            Text(
                                                text = cardTypeLine,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "Base: ${if (eur != "N/D") "€$eur" else "N/D"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Foil: ${if (eurFoil != "N/D") "€$eurFoil" else "N/D"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        Text(
                                            text = "USD: ${if (usd != "N/D") "$$usd" else "N/D"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDelete) { Text("Elimina Deck") }
                    Button(onClick = onDismiss) { Text("Chiudi") }
                }
            }
        }
    }

    inspectedEntry?.let { currentEntry ->
        CardArtworkDialog(
            entry = currentEntry,
            onDismiss = { inspectedEntry = null }
        )
    }
}

@Composable
private fun CommanderDamageDialog(
    targetPlayer: CommanderPlayerState,
    opponents: List<CommanderPlayerState>,
    onDismiss: () -> Unit,
    onSetDamage: (sourcePlayerId: Int, newDamage: Int, slot: CommanderSlot) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Danni Comandante • ${targetPlayer.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Limite letale: $MAX_COMMANDER_DAMAGE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(opponents, key = { it.id }) { sourcePlayer ->
                        val currentMain = (targetPlayer.commanderDamageFrom[sourcePlayer.id] ?: 0)
                            .coerceIn(0, MAX_COMMANDER_DAMAGE)
                        val mainTitle = sourcePlayer.commanderCard?.name ?: sourcePlayer.name

                        DamageRow(
                            title = if (sourcePlayer.partnerCard != null) "Main: $mainTitle" else mainTitle,
                            subtitle = "Da ${sourcePlayer.name}",
                            currentDamage = currentMain,
                            onDecrement = {
                                onSetDamage(sourcePlayer.id, currentMain - 1, CommanderSlot.MAIN)
                            },
                            onIncrement = {
                                onSetDamage(sourcePlayer.id, currentMain + 1, CommanderSlot.MAIN)
                            }
                        )

                        sourcePlayer.partnerCard?.let { partnerCard ->
                            val currentPartner = (targetPlayer.partnerDamageFrom[sourcePlayer.id] ?: 0)
                                .coerceIn(0, MAX_COMMANDER_DAMAGE)

                            DamageRow(
                                title = "Partner: ${partnerCard.name}",
                                subtitle = "Da ${sourcePlayer.name}",
                                currentDamage = currentPartner,
                                onDecrement = {
                                    onSetDamage(sourcePlayer.id, currentPartner - 1, CommanderSlot.PARTNER)
                                },
                                onIncrement = {
                                    onSetDamage(sourcePlayer.id, currentPartner + 1, CommanderSlot.PARTNER)
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(onClick = onDismiss) { Text("Fatto") }
                }
            }
        }
    }
}

@Composable
private fun DamageRow(
    title: String,
    subtitle: String,
    currentDamage: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    enabled = currentDamage > 0,
                    onClick = onDecrement
                ) {
                    Text("-", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    text = "$currentDamage/$MAX_COMMANDER_DAMAGE",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                IconButton(
                    enabled = currentDamage < MAX_COMMANDER_DAMAGE,
                    onClick = onIncrement
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Aumenta danno comandante"
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TableCombatPage(allCards: List<CardEntity>) {
    var numPlayers by remember { mutableIntStateOf(4) }
    var tableLayout by remember { mutableStateOf(TableLayoutMode.LIST) }
    var players by remember {
        mutableStateOf(
            (1..MAX_PLAYERS).map { index -> CommanderPlayerState(id = index, name = "Giocatore $index") }
        )
    }
    var editingPlayerId by remember { mutableStateOf<Int?>(null) }
    var damageTargetPlayerId by remember { mutableStateOf<Int?>(null) }
    var showTableSettingsDialog by remember { mutableStateOf(false) }

    var lastRollResult by remember { mutableStateOf<String?>(null) }
    var showRollDialog by remember { mutableStateOf(false) }

    val visiblePlayers = remember(players, numPlayers) {
        players.take(numPlayers)
    }

    val editingPlayer = remember(players, editingPlayerId) {
        players.firstOrNull { it.id == editingPlayerId }
    }

    val damageTargetPlayer = remember(visiblePlayers, damageTargetPlayerId) {
        visiblePlayers.firstOrNull { it.id == damageTargetPlayerId }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    damageTargetPlayerId = null
                    players = players.map {
                        it.copy(
                            life = INITIAL_COMMANDER_SCORE,
                            poisonCounters = 0,
                            commanderDamageFrom = emptyMap(),
                            partnerDamageFrom = emptyMap()
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Reset Partita", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            OutlinedButton(
                onClick = { showTableSettingsDialog = true },
                modifier = Modifier.weight(1f)
            ) {
                Text("Impostazioni Tavolo", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = "Lanci Rapidi",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                val scrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val diceSides = listOf(4, 6, 8, 10, 12, 20)
                    diceSides.forEach { sides ->
                        Button(
                            onClick = {
                                val result = Random.nextInt(1, sides + 1)
                                lastRollResult = "D$sides: Risultato $result"
                                showRollDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("D$sides")
                        }
                    }

                    Button(
                        onClick = {
                            val heads = Random.nextBoolean()
                            lastRollResult = "Moneta: ${if (heads) "TESTA" else "CROCE"}"
                            showRollDialog = true
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Moneta")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        PlayersCollectionLayout(
            players = visiblePlayers,
            layoutMode = tableLayout,
            modifier = Modifier.weight(1f),
            onOpenCommanderDamage = { playerId -> damageTargetPlayerId = playerId },
            onLongPressPlayer = { playerId -> editingPlayerId = playerId },
            onChangeLife = { playerId, delta ->
                players = updatePlayerLife(players, playerId, delta)
            },
            onChangePoison = { playerId, delta ->
                players = updatePlayerPoison(players, playerId, delta)
            }
        )
    }

    if (showRollDialog) {
        AlertDialog(
            onDismissRequest = { showRollDialog = false },
            title = { Text("Risultato Lancio") },
            text = { Text(lastRollResult ?: "") },
            confirmButton = {
                Button(onClick = { showRollDialog = false }) {
                    Text("OK")
                }
            }
        )
    }

    damageTargetPlayer?.let { target ->
        val opponents = visiblePlayers.filter { it.id != target.id }
        CommanderDamageDialog(
            targetPlayer = target,
            opponents = opponents,
            onDismiss = { damageTargetPlayerId = null },
            onSetDamage = { sourceId, newDamage, slot ->
                players = setPlayerCommanderDamage(players, target.id, sourceId, newDamage, slot)
            }
        )
    }

    if (showTableSettingsDialog) {
        TableSettingsDialog(
            numPlayers = numPlayers,
            tableLayout = tableLayout,
            onNumPlayersChange = { newCount ->
                numPlayers = newCount.coerceIn(MIN_PLAYERS, MAX_PLAYERS)
                if (damageTargetPlayerId != null && damageTargetPlayerId!! > numPlayers) {
                    damageTargetPlayerId = null
                }
            },
            onLayoutChange = { tableLayout = it },
            onDismiss = { showTableSettingsDialog = false }
        )
    }

    editingPlayer?.let { targetPlayer ->
        CommanderSelectionDialog(
            player = targetPlayer,
            allCards = allCards,
            onDismiss = { editingPlayerId = null },
            onSave = { updatedPlayer ->
                players = players.map { current ->
                    if (current.id == updatedPlayer.id) updatedPlayer else current
                }
                editingPlayerId = null
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayersCollectionLayout(
    players: List<CommanderPlayerState>,
    layoutMode: TableLayoutMode,
    modifier: Modifier = Modifier,
    onOpenCommanderDamage: (Int) -> Unit,
    onLongPressPlayer: (Int) -> Unit,
    onChangeLife: (Int, Int) -> Unit,
    onChangePoison: (Int, Int) -> Unit
) {
    val itemContent: @Composable (CommanderPlayerState) -> Unit = { player ->
        PlayerTableCard(
            player = player,
            onOpenCommanderDamage = { onOpenCommanderDamage(player.id) },
            onLongPressCard = { onLongPressPlayer(player.id) },
            onChangeLife = { delta -> onChangeLife(player.id, delta) },
            onChangePoison = { delta -> onChangePoison(player.id, delta) }
        )
    }

    when (layoutMode) {
        TableLayoutMode.LIST -> {
            LazyColumn(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                items(players, key = { it.id }) { player ->
                    itemContent(player)
                }
            }
        }

        TableLayoutMode.GRID -> {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = modifier,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                items(players, key = { it.id }) { player ->
                    itemContent(player)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerTableCard(
    player: CommanderPlayerState,
    onOpenCommanderDamage: () -> Unit,
    onLongPressCard: () -> Unit,
    onChangeLife: (Int) -> Unit,
    onChangePoison: (Int) -> Unit
) {
    val assignedCards = remember(player.commanderCard, player.partnerCard, player.companionCard) {
        listOfNotNull(
            player.commanderCard?.let { "Comandante" to it },
            player.partnerCard?.let { "Partner" to it },
            player.companionCard?.let { "Companion" to it }
        )
    }

    val totalCommanderDamageTaken = remember(player.commanderDamageFrom, player.partnerDamageFrom) {
        val mainSum = player.commanderDamageFrom.values.sumOf { it.coerceIn(0, MAX_COMMANDER_DAMAGE) }
        val partnerSum = player.partnerDamageFrom.values.sumOf { it.coerceIn(0, MAX_COMMANDER_DAMAGE) }
        mainSum + partnerSum
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onLongClick = onLongPressCard,
                onClick = {}
            )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = player.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(text = "Vita: ${player.life}")
                    Text(
                        text = "Veleno: ${player.poisonCounters}",
                        color = Color(0xFF4CAF50)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onChangeLife(-1) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Text("-", style = MaterialTheme.typography.titleMedium)
                        }
                        IconButton(
                            onClick = { onChangeLife(1) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Aumenta Vita"
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onChangePoison(-1) },
                            enabled = player.poisonCounters > 0,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Text("-", style = MaterialTheme.typography.titleSmall)
                        }
                        IconButton(
                            onClick = { onChangePoison(1) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Aumenta Veleno",
                                tint = Color(0xFF4CAF50)
                            )
                        }
                    }
                }
            }

            player.commanderCard?.let { cmdCard ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    Text(
                        text = "Cmd: ${cmdCard.name}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            player.partnerCard?.let { partnerCard ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Text(
                        text = "Partner: ${partnerCard.name}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            OutlinedButton(
                onClick = onOpenCommanderDamage,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                val badge = if (totalCommanderDamageTaken > 0) " ($totalCommanderDamageTaken)" else ""
                Text(
                    text = "Danni Cmd$badge",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (assignedCards.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    assignedCards.forEach { (roleLabel, card) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            NativeAsyncImage(
                                imageUrl = card.imageUrl,
                                contentDescription = "$roleLabel: ${card.name}",
                                modifier = Modifier
                                    .height(90.dp)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Text(
                                text = roleLabel,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SettingsPage(
    backgroundSettings: BackgroundSettings,
    localScryfallCardsCount: Int,
    onlineScryfallCardsCount: Int,
    onlineWorkerCombosCount: Int,
    onUpdateBackground: (BackgroundSettings) -> Unit,
    onReloadLocalAssets: () -> Unit,
    onSyncDatabase: () -> Unit
) {
    val context = LocalContext.current
    var urlDraft by remember(backgroundSettings.scryfallUrl) {
        mutableStateOf(backgroundSettings.scryfallUrl)
    }
    var showCreditsDialog by remember { mutableStateOf(false) }
    var localTwoCardCombosCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(context) {
        val loadedCombos = withContext(Dispatchers.IO) {
            try {
                ComboCatalog.loadOrderedComboLists(
                    context = context,
                    forceReload = false
                )
            } catch (_: Exception) {
                null
            }
        }
        localTwoCardCombosCount = loadedCombos?.flatten()?.size ?: 0
    }

    val appVersionName = remember(context) {
        try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            packageInfo.versionName?.takeIf { it.isNotBlank() } ?: "2.0.0"
        } catch (_: Exception) {
            "2.0.0"
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Alcuni provider non rilasciano permessi persistibili
            }
            onUpdateBackground(
                backgroundSettings.copy(
                    mode = BackgroundMode.DEVICE_IMAGE,
                    deviceImageUri = uri.toString()
                )
            )
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Sfondo & Palette Classica",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        FilterChip(
                            selected = backgroundSettings.mode == BackgroundMode.ASSET_IMAGE,
                            onClick = {
                                onUpdateBackground(backgroundSettings.copy(mode = BackgroundMode.ASSET_IMAGE))
                            },
                            label = { Text("Predefinito") }
                        )
                        FilterChip(
                            selected = backgroundSettings.mode == BackgroundMode.CLASSIC_GRADIENT,
                            onClick = {
                                onUpdateBackground(backgroundSettings.copy(mode = BackgroundMode.CLASSIC_GRADIENT))
                            },
                            label = { Text("Gradiente") }
                        )
                        FilterChip(
                            selected = backgroundSettings.mode == BackgroundMode.SCRYFALL_URL,
                            onClick = {
                                onUpdateBackground(backgroundSettings.copy(mode = BackgroundMode.SCRYFALL_URL))
                            },
                            label = { Text("Scryfall") }
                        )
                        FilterChip(
                            selected = backgroundSettings.mode == BackgroundMode.DEVICE_IMAGE,
                            onClick = { imagePickerLauncher.launch("image/*") },
                            label = { Text("Dispositivo") }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Colori Palette Classica:", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))

                    ClassicPalette.entries.forEach { palette ->
                        val isSelected = backgroundSettings.mode == BackgroundMode.CLASSIC_GRADIENT &&
                            backgroundSettings.palette == palette
                        val selectPalette = {
                            onUpdateBackground(
                                backgroundSettings.copy(
                                    mode = BackgroundMode.CLASSIC_GRADIENT,
                                    palette = palette
                                )
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = selectPalette)
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = selectPalette
                            )
                            Text(text = palette.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        label = { Text("URL Immagine Scryfall") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val cleanUrl = urlDraft.trim()
                                if (cleanUrl.isNotEmpty()) {
                                    onUpdateBackground(
                                        backgroundSettings.copy(
                                            mode = BackgroundMode.SCRYFALL_URL,
                                            scryfallUrl = cleanUrl
                                        )
                                    )
                                }
                            }
                        ) {
                            Text("Applica URL")
                        }
                        OutlinedButton(onClick = { imagePickerLauncher.launch("image/*") }) {
                            Text("Scegli da Dispositivo")
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Database & Informazioni",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Carte dal database locale: $localScryfallCardsCount",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Carte caricate online da Scryfall: $onlineScryfallCardsCount",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Combo a 2 carte in locale: $localTwoCardCombosCount",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Combo caricate online (Worker): $onlineWorkerCombosCount",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Versione applicazione: $appVersionName",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {},
                                onLongClick = { showCreditsDialog = true }
                            )
                            .padding(vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onReloadLocalAssets) {
                            Text("Ricarica Asset")
                        }
                        Button(onClick = onSyncDatabase) {
                            Text("Reimporta Locale")
                        }
                    }
                }
            }
        }
    }

    if (showCreditsDialog) {
        DeveloperCreditsDialog(
            moxfieldProfileUrl = DEVELOPER_MOXFIELD_URL,
            archidektProfileUrl = DEVELOPER_ARCHIDEKT_URL,
            githubProfileUrl = DEVELOPER_GITHUB_URL,
            appVersionName = appVersionName,
            onDismiss = { showCreditsDialog = false }
        )
    }
}

@Composable
private fun DeveloperCreditsDialog(
    moxfieldProfileUrl: String,
    archidektProfileUrl: String,
    githubProfileUrl: String,
    appVersionName: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    fun openExternalLink(targetUrl: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
            context.startActivity(intent)
        } catch (_: Exception) {
            // Nessun browser disponibile
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Crediti Sviluppatore",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Commander Toolbox v$appVersionName",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Creato e sviluppato da Keoniacco.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Profilo Moxfield:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = moxfieldProfileUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { openExternalLink(moxfieldProfileUrl) }
                )
                Text(
                    text = "Profilo Archidekt:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = archidektProfileUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { openExternalLink(archidektProfileUrl) }
                )
                Text(
                    text = "Profilo GitHub:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = githubProfileUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { openExternalLink(githubProfileUrl) }
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Chiudi")
            }
        }
    )
}

@Composable
private fun TableSettingsDialog(
    numPlayers: Int,
    tableLayout: TableLayoutMode,
    onNumPlayersChange: (Int) -> Unit,
    onLayoutChange: (TableLayoutMode) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(16.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Impostazioni Tavolo", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(12.dp))

                Text("Numero giocatori: $numPlayers", style = MaterialTheme.typography.bodyMedium)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 6.dp)
                ) {
                    Button(
                        enabled = numPlayers > MIN_PLAYERS,
                        onClick = { onNumPlayersChange(numPlayers - 1) }
                    ) { Text("-") }
                    Text(
                        text = "$numPlayers",
                        modifier = Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(
                        enabled = numPlayers < MAX_PLAYERS,
                        onClick = { onNumPlayersChange(numPlayers + 1) }
                    ) { Text("+") }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text("Layout del tavolo", style = MaterialTheme.typography.bodyMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    FilterChip(
                        selected = tableLayout == TableLayoutMode.LIST,
                        onClick = { onLayoutChange(TableLayoutMode.LIST) },
                        label = { Text("Lista") }
                    )
                    FilterChip(
                        selected = tableLayout == TableLayoutMode.GRID,
                        onClick = { onLayoutChange(TableLayoutMode.GRID) },
                        label = { Text("Griglia") }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss) { Text("Fatto") }
                }
            }
        }
    }
}

@Composable
private fun CommanderSelectionDialog(
    player: CommanderPlayerState,
    allCards: List<CardEntity>,
    onDismiss: () -> Unit,
    onSave: (CommanderPlayerState) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCommander by remember { mutableStateOf(player.commanderCard) }
    var selectedPartner by remember { mutableStateOf(player.partnerCard) }
    var selectedCompanion by remember { mutableStateOf(player.companionCard) }
    var selectingSlot by remember { mutableStateOf(CommanderSlotType.COMMANDER) }

    val isPartnerAvailable = remember(selectedCommander) {
        hasPartnerAbility(selectedCommander)
    }

    val filteredCards = remember(allCards, searchQuery, selectingSlot) {
        allCards.filter { card ->
            val matchesSearch = card.name.contains(searchQuery, ignoreCase = true)
            val matchesSlot = if (selectingSlot == CommanderSlotType.COMMANDER) {
                isCommanderCandidate(card)
            } else {
                true
            }
            matchesSearch && matchesSlot
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(16.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Seleziona Comandanti", style = MaterialTheme.typography.titleMedium)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CommanderSlotChip(
                        text = "Main: ${selectedCommander?.name ?: "Nessuno"}",
                        selected = selectingSlot == CommanderSlotType.COMMANDER,
                        onClick = { selectingSlot = CommanderSlotType.COMMANDER }
                    )

                    if (isPartnerAvailable) {
                        CommanderSlotChip(
                            text = "Partner: ${selectedPartner?.name ?: "Nessuno"}",
                            selected = selectingSlot == CommanderSlotType.PARTNER,
                            onClick = { selectingSlot = CommanderSlotType.PARTNER }
                        )
                    }

                    CommanderSlotChip(
                        text = "Companion: ${selectedCompanion?.name ?: "Nessuno"}",
                        selected = selectingSlot == CommanderSlotType.COMPANION,
                        onClick = { selectingSlot = CommanderSlotType.COMPANION }
                    )
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Cerca Carta") },
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(modifier = Modifier.height(200.dp)) {
                    items(filteredCards, key = { "${it.id}_${it.name}" }) { card ->
                        Text(
                            text = card.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    when (selectingSlot) {
                                        CommanderSlotType.COMMANDER -> {
                                            selectedCommander = card
                                            if (selectedPartner != null && !hasPartnerAbility(card)) {
                                                selectedPartner = null
                                            }
                                        }

                                        CommanderSlotType.PARTNER -> selectedPartner = card
                                        CommanderSlotType.COMPANION -> selectedCompanion = card
                                    }
                                }
                                .padding(8.dp)
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Annulla") }
                    Button(onClick = {
                        onSave(
                            player.copy(
                                commanderCard = selectedCommander,
                                partnerCard = selectedPartner,
                                companionCard = selectedCompanion
                            )
                        )
                    }) {
                        Text("Salva")
                    }
                }
            }
        }
    }
}

@Composable
private fun CommanderSlotChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    )
}

@Composable
private fun DeviceUriImage(
    uriString: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val context = LocalContext.current
    var imageBitmap by remember(uriString) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(uriString) {
        if (uriString.isBlank()) {
            imageBitmap = null
            return@LaunchedEffect
        }
        imageBitmap = withContext(Dispatchers.IO) {
            try {
                val uri = Uri.parse(uriString)
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    val bytes = inputStream.readBytes()
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    imageBitmap?.let {
        Image(
            bitmap = it,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale
        )
    }
}

@Composable
fun NativeAsyncImage(
    imageUrl: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    var imageBitmap by remember(imageUrl) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(imageUrl) {
        if (imageUrl.isBlank()) {
            imageBitmap = null
            return@LaunchedEffect
        }
        imageBitmap = withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    connection.inputStream.use { inputStream ->
                        val bytes = inputStream.readBytes()
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                connection?.disconnect()
            }
        }
    }

    imageBitmap?.let {
        Image(
            bitmap = it,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale
        )
    }
}

