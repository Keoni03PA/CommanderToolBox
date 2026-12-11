package com.keoniacco.commandertoolbox

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import com.keoniacco.commandertoolbox.combos.CardCombo
import com.keoniacco.commandertoolbox.combos.ComboCatalog
import com.keoniacco.commandertoolbox.data.AppDatabase
import com.keoniacco.commandertoolbox.models.CardEntity
import com.keoniacco.commandertoolbox.models.sanitizeCardEntities
import com.keoniacco.commandertoolbox.network.DataImporter
import com.keoniacco.commandertoolbox.utils.EntryStatus
import com.keoniacco.commandertoolbox.utils.ParsedDeckEntry
import com.keoniacco.commandertoolbox.utils.SavedDeck
import com.keoniacco.commandertoolbox.utils.estimateBracket
import com.keoniacco.commandertoolbox.utils.estimatePowerLevel
import com.keoniacco.commandertoolbox.utils.parseDecklistText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

private const val SCRYFALL_BULK_URL =
    "https://data.scryfall.io/oracle-cards/oracle-cards-default.json"
private const val LOCAL_ASSETS_FOLDER = "cards_db"
private const val DEFAULT_SCRYFALL_BG_URL =
    "https://cards.scryfall.io/border_crop/front/c/f/cf3a5253-1463-47e3-8a0a-da3d6b677a28.jpg?1562639752"
private const val INITIAL_COMMANDER_SCORE = 40
private const val MIN_PLAYERS = 2
private const val MAX_PLAYERS = 10

enum class AppPage(val title: String, val navIndexLabel: String) {
    DECKS("Deck & Analisi", "1"),
    TABLE("Tavolo", "2"),
    SETTINGS("Impostazioni", "3")
}

enum class BackgroundMode {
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
    val mode: BackgroundMode = BackgroundMode.CLASSIC_GRADIENT,
    val palette: ClassicPalette = ClassicPalette.OBSIDIAN,
    val scryfallUrl: String = DEFAULT_SCRYFALL_BG_URL,
    val deviceImageUri: String = ""
)

data class CommanderPlayerState(
    val id: Int,
    val name: String,
    val life: Int = INITIAL_COMMANDER_SCORE,
    val commanderCard: CardEntity? = null,
    val partnerCard: CardEntity? = null,
    val companionCard: CardEntity? = null,
    val commanderDamageFrom: Map<Int, Int> = emptyMap()
)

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

private fun updatePlayerCommanderDamage(
    players: List<CommanderPlayerState>,
    targetPlayerId: Int,
    sourcePlayerId: Int,
    delta: Int
): List<CommanderPlayerState> {
    return players.map { player ->
        if (player.id == targetPlayerId) {
            val currentScore = player.commanderDamageFrom[sourcePlayerId] ?: INITIAL_COMMANDER_SCORE
            player.copy(
                commanderDamageFrom = player.commanderDamageFrom + (sourcePlayerId to (currentScore + delta))
            )
        } else {
            player
        }
    }
}

private fun formatCardPriceSummary(card: CardEntity?): String {
    if (card == null) return "Prezzo: N/D"
    val eurPart = if (card.priceEur != "N/D") "€${card.priceEur}" else "€ N/D"
    val eurFoilPart = if (card.priceEurFoil != "N/D") "Foil €${card.priceEurFoil}" else "Foil N/D"
    val usdPart = if (card.priceUsd != "N/D") "$$${card.priceUsd}" else "$ N/D"
    return "$eurPart • $eurFoilPart • $usdPart"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val database = AppDatabase.getDatabase(this)
        val cardDao = database.cardDao()
        val importer = DataImporter(cardDao)

        setContent {
            MaterialTheme {
                val coroutineScope = rememberCoroutineScope()
                var syncJob by remember { mutableStateOf<Job?>(null) }
                var allCards by remember { mutableStateOf<List<CardEntity>>(emptyList()) }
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
                                importer.importAllChunksFromAssets(
                                    context = this@MainActivity,
                                    folderName = LOCAL_ASSETS_FOLDER
                                ) { progress, message ->
                                    syncProgress = (progress * 0.85f).coerceIn(0.05f, 0.85f)
                                    syncStatusMessage = message
                                }
                            } else {
                                syncProgress = 0.65f
                                syncStatusMessage = "Lettura carte dal database locale..."
                            }

                            syncProgress = 0.88f
                            syncStatusMessage = "Caricamento catalogo combo locali..."
                            ComboCatalog.loadAllCombos(
                                context = this@MainActivity,
                                forceReload = forceReimportAssets
                            )

                            syncProgress = 0.95f
                            val cards = reloadCardsFromDb()
                            syncProgress = 1.0f
                            syncStatusMessage = "Database pronto (${cards.size} carte)"
                        } catch (_: Exception) {
                            reloadCardsFromDb()
                            syncProgress = 1.0f
                            syncStatusMessage = "Caricamento completato con avvisi"
                        }

                        delay(300)
                        isSyncingDb = false
                    }
                }

                fun syncFromRemoteScryfall() {
                    syncJob?.cancel()
                    syncJob = coroutineScope.launch {
                        isSyncingDb = true
                        syncProgress = 0.10f
                        syncStatusMessage = "Aggiornamento da Scryfall in corso..."

                        try {
                            importer.syncDatabaseFromUrl(SCRYFALL_BULK_URL) { progress, message ->
                                syncProgress = progress
                                syncStatusMessage = message
                            }
                            val cards = reloadCardsFromDb()
                            syncProgress = 1.0f
                            syncStatusMessage = "Aggiornamento completato (${cards.size} carte)"
                        } catch (_: Exception) {
                            reloadCardsFromDb()
                            syncProgress = 1.0f
                            syncStatusMessage = "Aggiornamento remoto non riuscito (dati locali attivi)"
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
                        isSyncingDb = isSyncingDb,
                        syncProgress = syncProgress,
                        syncStatusMessage = syncStatusMessage,
                        onReloadLocalAssets = { initializeLocalData(forceReimportAssets = true) },
                        onForceSyncDatabase = ::syncFromRemoteScryfall
                    )
                }
            }
        }
    }
}

@Composable
fun CommanderToolboxApp(
    allCards: List<CardEntity>,
    isSyncingDb: Boolean,
    syncProgress: Float,
    syncStatusMessage: String,
    onReloadLocalAssets: () -> Unit,
    onForceSyncDatabase: () -> Unit
) {
    var currentPage by remember { mutableStateOf(AppPage.DECKS) }
    var savedDecks by remember { mutableStateOf<List<SavedDeck>>(emptyList()) }
    var selectedDeckId by remember { mutableStateOf<String?>(null) }
    var backgroundSettings by remember { mutableStateOf(BackgroundSettings()) }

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
                        label = { Text(page.title) },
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
                            onOpenDeck = { deck -> selectedDeckId = deck.id }
                        )

                        AppPage.TABLE -> TableCombatPage(allCards = allCards)

                        AppPage.SETTINGS -> SettingsPage(
                            backgroundSettings = backgroundSettings,
                            cardsCount = allCards.size,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DecksAndAnalysisPage(
    allCards: List<CardEntity>,
    savedDecks: List<SavedDeck>,
    onAddDeck: (SavedDeck) -> Unit,
    onDeleteDeck: (String) -> Unit,
    onOpenDeck: (SavedDeck) -> Unit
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
                        text = "Premi \"Importa Decklist\", incolla la lista e premi \"Analizza\" per aggiungere un deck con Power Level e Bracket.",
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
                                    text = "Power Level: ${deck.powerLevel}/10  •  Bracket: ${deck.bracket}  •  Carte: $cardCount",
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
            }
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
    onSaveDeck: (SavedDeck) -> Unit
) {
    val context = LocalContext.current
    var deckName by remember { mutableStateOf("") }
    var decklistInput by remember { mutableStateOf("") }
    var parsedEntries by remember { mutableStateOf<List<ParsedDeckEntry>>(emptyList()) }
    var analyzedPower by remember { mutableIntStateOf(0) }
    var analyzedBracket by remember { mutableIntStateOf(0) }
    var hasAnalyzed by remember { mutableStateOf(false) }
    var isFetchingCombos by remember { mutableStateOf(false) }
    var detectedCombos by remember { mutableStateOf<List<CardCombo>>(emptyList()) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(12.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Importa & Analizza Decklist", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = deckName,
                    onValueChange = { deckName = it },
                    label = { Text("Nome Deck (opzionale)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = decklistInput,
                    onValueChange = {
                        decklistInput = it
                        hasAnalyzed = false
                    },
                    label = { Text("Incolla la decklist") },
                    placeholder = { Text("1 Sol Ring\n1 Command Tower") },
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    enabled = !isFetchingCombos,
                    onClick = {
                        val entries = parseDecklistText(decklistInput, allCards)
                        parsedEntries = entries
                        analyzedPower = estimatePowerLevel(entries)
                        analyzedBracket = estimateBracket(analyzedPower)
                        hasAnalyzed = true
                        isFetchingCombos = true
                        detectedCombos = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isFetchingCombos) {
                        CircularProgressIndicator(
                            modifier = Modifier.height(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Analizzando e cercando combo...")
                    } else {
                        Text("Analizza")
                    }
                }

                if (hasAnalyzed) {
                    val totalCards = parsedEntries.sumOf { it.quantity }
                    val validCount = parsedEntries.count { it.status == EntryStatus.VALID_COMMANDER }
                    val illegalCount = parsedEntries.count { it.status == EntryStatus.ILLEGAL_COMMANDER }
                    val errorCount = parsedEntries.count { it.status == EntryStatus.ERROR_CARD }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Power Level: $analyzedPower/10  •  Bracket: $analyzedBracket",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Carte: $totalCards | Valide: $validCount | Non adatte: $illegalCount | Errate: $errorCount",
                        style = MaterialTheme.typography.bodySmall
                    )

                    LaunchedEffect(parsedEntries) {
                        isFetchingCombos = true
                        val cardNames = parsedEntries.map { it.cardName.trim() }.toSet()
                        detectedCombos = ComboCatalog.findTwoCardCombos(context, cardNames)
                        isFetchingCombos = false
                    }

                    if (isFetchingCombos) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.height(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                "Ricerca combo infinite nel catalogo locale...",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else if (detectedCombos.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Combo infinite a 2 carte rilevate (${detectedCombos.size}):",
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
                                    Spacer(modifier = Modifier.height(2.dp))
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    LazyColumn(
                        modifier = Modifier.height(110.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(parsedEntries) { entry ->
                            DeckEntryRow(entry = entry)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Annulla") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = hasAnalyzed && parsedEntries.isNotEmpty() && !isFetchingCombos,
                        onClick = {
                            val finalTitle = deckName.trim().ifEmpty {
                                parsedEntries.firstOrNull()?.cardName?.let { "Deck $it" } ?: "Nuovo Deck"
                            }
                            onSaveDeck(
                                SavedDeck(
                                    id = UUID.randomUUID().toString(),
                                    name = finalTitle,
                                    powerLevel = analyzedPower,
                                    bracket = analyzedBracket,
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

@Composable
private fun CardArtworkDialog(
    entry: ParsedDeckEntry,
    onDismiss: () -> Unit
) {
    val card = entry.matchedCard
    val imageUrl = card?.imageUrl.orEmpty()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = card?.name ?: entry.cardName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (!card?.typeLine.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = card!!.typeLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (imageUrl.isNotBlank()) {
                    NativeAsyncImage(
                        imageUrl = imageUrl,
                        contentDescription = card?.name ?: entry.cardName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 420.dp)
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
                            .height(200.dp)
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
private fun DeckDetailDialog(
    deck: SavedDeck,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val totalCards = deck.entries.sumOf { it.quantity }
    var detectedCombos by remember(deck.entries) { mutableStateOf<List<CardCombo>>(emptyList()) }
    var isFetching by remember { mutableStateOf(false) }
    var inspectedEntry by remember { mutableStateOf<ParsedDeckEntry?>(null) }

    LaunchedEffect(deck.entries) {
        isFetching = true
        val cardNames = deck.entries.map { it.cardName.trim() }.toSet()
        detectedCombos = ComboCatalog.findTwoCardCombos(context, cardNames)
        isFetching = false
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
                    text = "Power Level: ${deck.powerLevel}/10  •  Bracket: ${deck.bracket}",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Carte totali: $totalCards",
                    style = MaterialTheme.typography.bodyMedium
                )

                if (isFetching) {
                    Spacer(modifier = Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.height(20.dp))
                } else if (detectedCombos.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                text = "Combo Infinite Rilevate (${detectedCombos.size}):",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                            detectedCombos.forEach { combo ->
                                Text(
                                    text = "${combo.name} (${combo.card1} + ${combo.card2})",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Carte del mazzo (tocca una carta per vedere la grafica):",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier.height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(deck.entries) { entry ->
                        val card = entry.matchedCard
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
                                        if (!card?.typeLine.isNullOrBlank()) {
                                            Text(
                                                text = card!!.typeLine,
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
                                            text = "Base: ${if (card != null && card.priceEur != "N/D") "€${card.priceEur}" else "N/D"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Foil: ${if (card != null && card.priceEurFoil != "N/D") "€${card.priceEurFoil}" else "N/D"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        Text(
                                            text = "USD: ${if (card != null && card.priceUsd != "N/D") "$${card.priceUsd}" else "N/D"}",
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
    var activeCommanderSourceId by remember { mutableStateOf<Int?>(null) }
    var showTableSettingsDialog by remember { mutableStateOf(false) }

    val visiblePlayers = remember(players, numPlayers) {
        players.take(numPlayers)
    }

    val activeCommanderSource = remember(players, activeCommanderSourceId) {
        players.firstOrNull { it.id == activeCommanderSourceId }
    }

    val editingPlayer = remember(players, editingPlayerId) {
        players.firstOrNull { it.id == editingPlayerId }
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
                    activeCommanderSourceId = null
                    players = players.map {
                        it.copy(life = INITIAL_COMMANDER_SCORE, commanderDamageFrom = emptyMap())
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

        if (activeCommanderSource != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Comandante attivo: ${activeCommanderSource.commanderCard?.name ?: activeCommanderSource.name}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { activeCommanderSourceId = null }) {
                        Text("Fine")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        PlayersCollectionLayout(
            players = visiblePlayers,
            layoutMode = tableLayout,
            activeCommanderSource = activeCommanderSource,
            modifier = Modifier.weight(1f),
            onSelectActiveCommander = { sourceId ->
                activeCommanderSourceId = if (activeCommanderSourceId == sourceId) null else sourceId
            },
            onLongPressPlayer = { playerId -> editingPlayerId = playerId },
            onChangeLife = { playerId, delta ->
                players = updatePlayerLife(players, playerId, delta)
            },
            onChangeCommanderDamage = { targetId, sourceId, delta ->
                players = updatePlayerCommanderDamage(players, targetId, sourceId, delta)
            }
        )
    }

    if (showTableSettingsDialog) {
        TableSettingsDialog(
            numPlayers = numPlayers,
            tableLayout = tableLayout,
            onNumPlayersChange = { newCount ->
                numPlayers = newCount.coerceIn(MIN_PLAYERS, MAX_PLAYERS)
                if (activeCommanderSourceId != null && activeCommanderSourceId!! > numPlayers) {
                    activeCommanderSourceId = null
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
    activeCommanderSource: CommanderPlayerState?,
    modifier: Modifier = Modifier,
    onSelectActiveCommander: (Int) -> Unit,
    onLongPressPlayer: (Int) -> Unit,
    onChangeLife: (Int, Int) -> Unit,
    onChangeCommanderDamage: (Int, Int, Int) -> Unit
) {
    val itemContent: @Composable (CommanderPlayerState) -> Unit = { player ->
        PlayerTableCard(
            player = player,
            activeCommanderSource = activeCommanderSource,
            onSelectActiveCommander = { onSelectActiveCommander(player.id) },
            onLongPressCard = { onLongPressPlayer(player.id) },
            onChangeLife = { delta -> onChangeLife(player.id, delta) },
            onChangeCommanderDamage = { sourceId, delta ->
                onChangeCommanderDamage(player.id, sourceId, delta)
            }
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
    activeCommanderSource: CommanderPlayerState?,
    onSelectActiveCommander: (Int) -> Unit,
    onLongPressCard: () -> Unit,
    onChangeLife: (Int) -> Unit,
    onChangeCommanderDamage: (Int, Int) -> Unit
) {
    val assignedCards = remember(player.commanderCard, player.partnerCard, player.companionCard) {
        listOfNotNull(
            player.commanderCard?.let { "Comandante" to it },
            player.partnerCard?.let { "Partner" to it },
            player.companionCard?.let { "Companion" to it }
        )
    }

    val showCommanderDamageForOther = activeCommanderSource != null && activeCommanderSource.id != player.id
    val currentCmdScore = activeCommanderSource?.let { src ->
        player.commanderDamageFrom[src.id] ?: INITIAL_COMMANDER_SCORE
    } ?: INITIAL_COMMANDER_SCORE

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
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onChangeLife(-1) }) {
                        Text("-", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = { onChangeLife(1) }) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Aumenta Vita"
                        )
                    }
                }
            }

            player.commanderCard?.let { cmdCard ->
                val isSelectedSource = activeCommanderSource?.id == player.id
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelectedSource) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .combinedClickable(
                            onLongClick = { onSelectActiveCommander(player.id) },
                            onClick = {}
                        )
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

            if (showCommanderDamageForOther) {
                val sourcePlayer = activeCommanderSource ?: return@Column
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Vs ${sourcePlayer.commanderCard?.name ?: sourcePlayer.name}: $currentCmdScore",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onChangeCommanderDamage(sourcePlayer.id, -1) }) {
                            Text("-", style = MaterialTheme.typography.titleMedium)
                        }
                        IconButton(onClick = { onChangeCommanderDamage(sourcePlayer.id, 1) }) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Aumenta Punteggio Comandante"
                            )
                        }
                    }
                }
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

@Composable
private fun SettingsPage(
    backgroundSettings: BackgroundSettings,
    cardsCount: Int,
    onUpdateBackground: (BackgroundSettings) -> Unit,
    onReloadLocalAssets: () -> Unit,
    onSyncDatabase: () -> Unit
) {
    val context = LocalContext.current
    var urlDraft by remember(backgroundSettings.scryfallUrl) {
        mutableStateOf(backgroundSettings.scryfallUrl)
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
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
                    Text("Carte in cache locale: $cardsCount", style = MaterialTheme.typography.bodyMedium)
                    Text("Versione applicazione: 1.0.0", style = MaterialTheme.typography.bodySmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onReloadLocalAssets) {
                            Text("Ricarica Asset")
                        }
                        Button(onClick = onSyncDatabase) {
                            Text("Aggiorna da Scryfall")
                        }
                    }
                }
            }
        }
    }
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
