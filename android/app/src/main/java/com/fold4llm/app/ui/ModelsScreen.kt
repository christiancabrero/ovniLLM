package com.fold4llm.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fold4llm.app.data.ModelCatalog
import com.fold4llm.app.data.ModelEntry
import com.fold4llm.app.engine.AppUiState
import com.fold4llm.app.engine.EngineViewModel
import com.fold4llm.app.service.ModelDownloadService
import com.fold4llm.app.ui.theme.AccentAmber
import com.fold4llm.app.ui.theme.AccentCyan
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.AccentRose
import com.fold4llm.app.ui.theme.SurfaceDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelsScreen(
    state: AppUiState,
    viewModel: EngineViewModel,
    onPickSafGguf: () -> Unit,
    onGoChat: () -> Unit
) {
    val dl by ModelDownloadService.state.collectAsState()
    var manualPath by rememberSaveable { mutableStateOf("") }
    var manualLicense by rememberSaveable { mutableStateOf("Apache-2.0") }
    var showImportBox by rememberSaveable { mutableStateOf(false) }
    var showAddLibraryDialog by rememberSaveable { mutableStateOf(false) }
    var selectedFilter by rememberSaveable { mutableStateOf("ALL") }
    var selectedFamily by rememberSaveable { mutableStateOf("ALL") }
    var onlyUncensored by rememberSaveable { mutableStateOf(false) }
    var wasLoadingModel by remember { mutableStateOf(state.isLoadingModel) }
    var justLoadedModelName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.isLoadingModel, state.loadedModel?.id) {
        if (wasLoadingModel && !state.isLoadingModel && state.loadedModel != null) {
            justLoadedModelName = state.loadedModel.displayName
        }
        wasLoadingModel = state.isLoadingModel
    }

    justLoadedModelName?.let { loadedName ->
        AlertDialog(
            onDismissRequest = { justLoadedModelName = null },
            containerColor = SurfaceDark,
            title = {
                Text("Modelo cargado en RAM", fontWeight = FontWeight.Bold, color = AccentEmerald)
            },
            text = {
                Text(
                    "$loadedName está listo para conversar (${state.loadInfo?.backend ?: "100% local"}).\n¿Quieres abrir el Chat ahora?",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(onClick = {
                    justLoadedModelName = null
                    onGoChat()
                }) {
                    Text("Abrir Chat")
                }
            },
            dismissButton = {
                TextButton(onClick = { justLoadedModelName = null }) {
                    Text("Seguir en Modelos")
                }
            }
        )
    }

    val tierFiltered = when (selectedFilter) {
        "FAVORITES" -> state.models.filter { it.isFavorite }
        "FAST" -> state.models
            .filter { isFastModel(it) }
            .sortedBy { fastSpeedRank(it) }
        "DOWNLOADED" -> state.models.filter { it.isDownloaded }
        "TRANSLATION" -> state.models.filter { "Traducción" in ModelCatalog.inferCategories(it) }
        "CODING" -> state.models.filter { "Código" in ModelCatalog.inferCategories(it) }
        "VISION" -> state.models.filter { "Visión" in ModelCatalog.inferCategories(it) }
        "AGENT" -> state.models.filter { "Agente/Web" in ModelCatalog.inferCategories(it) }
        "CYBER" -> state.models.filter { "Ciberseguridad" in ModelCatalog.inferCategories(it) }
        "NPU" -> state.models.filter { it.expectedSizeBytes in 1L..1_250_000_000L }
        "COMPACT" -> state.models.filter { it.expectedSizeBytes in 1_250_000_001L..3_500_000_000L }
        "MOE" -> state.models.filter {
            it.totalParams.contains("MoE", ignoreCase = true) || it.expectedSizeBytes > 3_500_000_000L
        }
        else -> state.models.sortedByDescending { it.isFavorite }
    }
    val familyFiltered = if (selectedFamily == "ALL") {
        tierFiltered
    } else {
        tierFiltered.filter { selectedFamily in ModelCatalog.inferFamilies(it) }
    }
    val filteredModels = if (onlyUncensored) {
        familyFiltered.filter { "Uncensored" in ModelCatalog.inferCategories(it) }
    } else familyFiltered

    if (showAddLibraryDialog) {
        AddModelLibraryDialog(
            existingIds = state.models.map { it.id }.toSet(),
            onAdd = { entry, downloadNow ->
                viewModel.addModelFromLibrary(entry, startDownloadNow = downloadNow)
            },
            onDismiss = { showAddLibraryDialog = false }
        )
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(12.dp)
    ) {
        item {
            Surface(color = SurfaceDark, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Administrador de Modelos GGUF", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Importa archivos grandes sin duplicarlos (vía ruta directa o SAF) o descarga desde Hugging Face con verificación SHA-256.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(onClick = { showAddLibraryDialog = true }) {
                            Text("+ Añadir modelos (${ModelCatalog.extendedLibrary.size})", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = onPickSafGguf) {
                            Text("Importar GGUF (SAF)", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { showImportBox = !showImportBox }) {
                            Text("Ruta sin copiar", fontSize = 12.sp)
                        }
                        TextButton(onClick = { viewModel.refreshCatalog() }) {
                            Text("Refrescar", fontSize = 12.sp)
                        }
                    }

                    if (showImportBox) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = manualPath,
                            onValueChange = { manualPath = it },
                            label = { Text("Ruta absoluta .gguf (ej. /sdcard/Download/...)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = manualLicense,
                            onValueChange = { manualLicense = it },
                            label = { Text("Licencia / procedencia") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Button(onClick = {
                            viewModel.registerLocalPath(manualPath, "", manualLicense, "Ruta local directa")
                            manualPath = ""
                            showImportBox = false
                        }) {
                            Text("Registrar sin duplicar")
                        }
                    }

                    if (dl.activeModelId != null) {
                        Spacer(Modifier.height(10.dp))
                        val frac = if (dl.totalBytes > 0) (dl.downloadedBytes.toFloat() / dl.totalBytes.toFloat()) else 0f
                        Text("${dl.fileName} · ${dl.stage}", fontSize = 12.sp, color = AccentCyan)
                        LinearProgressIndicator(
                            progress = { frac.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${formatBytes(dl.downloadedBytes)} / ${formatBytes(dl.totalBytes)}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextSecondary
                            )
                            TextButton(onClick = { viewModel.cancelDownload() }) {
                                Text("Cancelar descarga", color = AccentRose, fontSize = 11.sp)
                            }
                        }
                    }
                    dl.error?.let {
                        Text("Error descarga: $it", color = AccentRose, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    }

                    Spacer(Modifier.height(8.dp))
                    val uncensoredCount = state.models.count { "Uncensored" in ModelCatalog.inferCategories(it) }
                    val favCount = state.models.count { it.isFavorite }
                    val transCount = state.models.count { "Traducción" in ModelCatalog.inferCategories(it) }
                    val codeCount = state.models.count { "Código" in ModelCatalog.inferCategories(it) }
                    val visionCount = state.models.count { "Visión" in ModelCatalog.inferCategories(it) }
                    val agentCount = state.models.count { "Agente/Web" in ModelCatalog.inferCategories(it) }
                    val cyberCount = state.models.count { "Ciberseguridad" in ModelCatalog.inferCategories(it) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        val filters = listOf(
                            "ALL" to "Todos (${state.models.size})",
                            "FAVORITES" to "★ Favoritos ($favCount)",
                            "FAST" to "Más rápidos",
                            "DOWNLOADED" to "En disco (${state.models.count { it.isDownloaded }})",
                            "TRANSLATION" to "Traducción ($transCount)",
                            "CODING" to "Código ($codeCount)",
                            "VISION" to "Visión ($visionCount)",
                            "AGENT" to "Agente/Web ($agentCount)",
                            "CYBER" to "Cyber/IT ($cyberCount)",
                            "NPU" to "NPU ≤1.25 GB",
                            "COMPACT" to "Compactos",
                            "MOE" to "MoE / 4–7 GB"
                        )
                        filters.forEach { (key, label) ->
                            FilterChip(
                                selected = selectedFilter == key,
                                onClick = { selectedFilter = key },
                                label = {
                                    Text(
                                        label,
                                        fontSize = 10.sp,
                                        color = when {
                                            key == "FAVORITES" && selectedFilter == "FAVORITES" -> AccentAmber
                                            key in setOf("FAST", "TRANSLATION", "CODING") && selectedFilter == key -> AccentEmerald
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            )
                        }
                        FilterChip(
                            selected = onlyUncensored,
                            onClick = { onlyUncensored = !onlyUncensored },
                            label = {
                                Text(
                                    "Uncensored ($uncensoredCount)",
                                    fontSize = 10.sp,
                                    color = if (onlyUncensored) AccentAmber else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        )
                    }

                    // Smart family / publisher filters auto-derived from model names
                    val familyCounts = remember(state.models) {
                        val map = linkedMapOf<String, Int>()
                        val order = listOf("Qwen", "Gemma", "DeepSeek", "Nvidia", "Unsloth", "Jan", "Spark", "Llama", "Granite", "LFM", "Mistral", "Phi", "SmolLM")
                        order.forEach { fam ->
                            val c = state.models.count { fam in ModelCatalog.inferFamilies(it) }
                            if (c > 0) map[fam] = c
                        }
                        map
                    }
                    if (familyCounts.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                            FilterChip(
                                selected = selectedFamily == "ALL",
                                onClick = { selectedFamily = "ALL" },
                                label = { Text("Familia: Todas", fontSize = 10.sp) }
                            )
                            familyCounts.forEach { (fam, count) ->
                                FilterChip(
                                    selected = selectedFamily == fam,
                                    onClick = { selectedFamily = if (selectedFamily == fam) "ALL" else fam },
                                    label = {
                                        Text(
                                            "$fam ($count)",
                                            fontSize = 10.sp,
                                            color = if (selectedFamily == fam) AccentCyan else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        items(filteredModels, key = { it.id }) { model ->
            ModelCard(
                model = model,
                isLoaded = state.loadedModel?.id == model.id,
                isBusy = state.isLoadingModel || state.isGenerating || state.isBenchmarking,
                isDownloading = dl.activeModelId == model.id,
                onToggleFavorite = { viewModel.toggleFavorite(model.id) },
                onLoad = { viewModel.loadModel(model) },
                onUnload = { viewModel.unloadModel() },
                onOpenChat = onGoChat,
                onDownload = { viewModel.downloadModel(model) },
                onDelete = { viewModel.deleteModelFile(model) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    model: ModelEntry,
    isLoaded: Boolean,
    isBusy: Boolean,
    isDownloading: Boolean,
    onToggleFavorite: () -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onOpenChat: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = model.displayName,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (model.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = if (model.isFavorite) "Quitar de favoritos" else "Marcar como favorito",
                        tint = if (model.isFavorite) AccentAmber else TextSecondary
                    )
                }
                val badgeText = when {
                    isLoaded -> "CARGADO"
                    model.isDownloaded -> "EN DISCO"
                    else -> "NO DESCARGADO"
                }
                val badgeColor = when {
                    isLoaded -> AccentEmerald
                    model.isDownloaded -> AccentCyan
                    else -> TextSecondary
                }
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            Spacer(Modifier.height(6.dp))

            val catTags = ModelCatalog.inferCategories(model)
            val famTags = ModelCatalog.inferFamilies(model)
            if (catTags.isNotEmpty() || famTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(bottom = 6.dp)
                ) {
                    catTags.forEach { tag ->
                        val c = when (tag) {
                            "Traducción" -> AccentEmerald
                            "Código" -> AccentCyan
                            "Uncensored" -> AccentAmber
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Text(
                            text = tag,
                            color = c,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(c.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    famTags.forEach { fam ->
                        Text(
                            text = fam,
                            color = TextSecondary,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .background(SurfaceVariantDark, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceVariantDark, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text("Origen: ${model.repoId}", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text("Licencia: ${model.license}", fontSize = 11.sp, color = AccentEmerald)
                Text(
                    "Parámetros: ${model.totalParams} · Activos: ${model.activeParams}",
                    fontSize = 11.sp
                )
                Text(
                    "Cuantización: ${model.quantization} · Tamaño: ${formatBytes(model.expectedSizeBytes)}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                if (model.verifiedSha256.isNotBlank()) {
                    Text(
                        "SHA-256 verificado: ${model.verifiedSha256.take(16)}...",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = AccentEmerald
                    )
                }
                if (model.isCommunityUncensored) {
                    Text(
                        "Aviso: variante comunitaria uncensored/abliterated (revisar calidad y riesgos de formato).",
                        fontSize = 11.sp,
                        color = AccentAmber
                    )
                }
                if (model.provenanceNotes.isNotBlank()) {
                    Text(model.provenanceNotes, fontSize = 11.sp, color = TextSecondary)
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isLoaded) {
                    Button(onClick = onOpenChat, enabled = !isBusy) {
                        Text("Abrir Chat", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onUnload, enabled = !isBusy) {
                        Text("Descargar RAM", color = AccentAmber, fontSize = 12.sp)
                    }
                } else if (model.isDownloaded) {
                    Button(onClick = onLoad, enabled = !isBusy) {
                        Text("Cargar modelo", fontSize = 12.sp)
                    }
                    TextButton(onClick = onDelete, enabled = !isBusy) {
                        Text("Eliminar", color = AccentRose, fontSize = 12.sp)
                    }
                } else if (model.downloadUrl.isNotBlank()) {
                    Button(onClick = onDownload, enabled = !isDownloading) {
                        Text("Descargar (${formatBytes(model.expectedSizeBytes)})", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddModelLibraryDialog(
    existingIds: Set<String>,
    onAdd: (ModelEntry, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var tier by rememberSaveable { mutableStateOf("ALL") }
    var onlyUncensored by rememberSaveable { mutableStateOf(false) }

    val itemsList = ModelCatalog.extendedLibrary.filter { entry ->
        val matchesTier = when (tier) {
            "FAST" -> isFastModel(entry)
            "TRANSLATION" -> "Traducción" in ModelCatalog.inferCategories(entry)
            "CODING" -> "Código" in ModelCatalog.inferCategories(entry)
            "NPU" -> entry.expectedSizeBytes <= 1_250_000_000L
            "COMPACT" -> entry.expectedSizeBytes in 1_250_000_001L..3_500_000_000L
            "MID" -> entry.expectedSizeBytes > 3_500_000_000L
            else -> true
        }
        val matchesUnc = !onlyUncensored || entry.isCommunityUncensored
        val q = query.trim().lowercase()
        val matchesQ = q.isEmpty() ||
            entry.displayName.lowercase().contains(q) ||
            entry.repoId.lowercase().contains(q) ||
            entry.provenanceNotes.lowercase().contains(q) ||
            entry.totalParams.lowercase().contains(q)
        matchesTier && matchesUnc && matchesQ
    }.let { list -> if (tier == "FAST") list.sortedBy { fastSpeedRank(it) } else list }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Añadir modelos compatibles (${ModelCatalog.extendedLibrary.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "Todos verificados con SHA-256 real y seguros para HyperOS 3 (≤ 4.7 GiB).",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.75f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Buscar Dolphin, Qwen, Gemma, Phi, Coder...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "ALL" to "Todos",
                        "FAST" to "Más rápidos",
                        "TRANSLATION" to "Traducción",
                        "CODING" to "Código",
                        "NPU" to "NPU ≤1.25 GB",
                        "COMPACT" to "1.5–3 GB",
                        "MID" to "4–7 GB"
                    ).forEach { (k, lbl) ->
                        FilterChip(
                            selected = tier == k,
                            onClick = { tier = k },
                            label = { Text(lbl, fontSize = 10.sp) }
                        )
                    }
                    FilterChip(
                        selected = onlyUncensored,
                        onClick = { onlyUncensored = !onlyUncensored },
                        label = {
                            Text(
                                "Uncensored",
                                fontSize = 10.sp,
                                color = if (onlyUncensored) AccentAmber else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    )
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(itemsList, key = { it.id }) { entry ->
                        val alreadyAdded = entry.id in existingIds
                        Surface(
                            color = SurfaceVariantDark,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        entry.displayName,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val tag = if (entry.expectedSizeBytes <= 1_250_000_000L) "NPU v75" else formatBytes(entry.expectedSizeBytes)
                                    Text(
                                        tag,
                                        color = if (entry.expectedSizeBytes <= 1_250_000_000L) AccentEmerald else AccentCyan,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    "${entry.totalParams} · ${entry.quantization} · ${entry.license}",
                                    fontSize = 10.sp,
                                    color = TextSecondary,
                                    fontFamily = FontFamily.Monospace
                                )
                                if (entry.isCommunityUncensored) {
                                    Text("Uncensored / Abliterated (comunitario)", fontSize = 10.sp, color = AccentAmber)
                                }
                                Text(entry.provenanceNotes, fontSize = 10.sp, color = TextSecondary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (alreadyAdded) {
                                        Text(
                                            "Ya en tu lista ✓",
                                            color = AccentEmerald,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    } else {
                                        FilledTonalButton(onClick = { onAdd(entry, false) }) {
                                            Text("+ Añadir", fontSize = 11.sp)
                                        }
                                        TextButton(onClick = {
                                            onAdd(entry, true)
                                            onDismiss()
                                        }) {
                                            Text("Añadir y descargar", fontSize = 11.sp, color = AccentCyan)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        }
    )
}

private fun isFastModel(m: ModelEntry): Boolean {
    // 1) Models <= 1.25 GB run 100% on Hexagon NPU v75 (35-92 tok/s)
    if (m.expectedSizeBytes in 1L..1_250_000_000L) return true
    // 2) Fast sparse MoEs with <= 1.5B active params in Q4_K_M (20-27 tok/s)
    val isFastMoe = (m.architecture in setOf("granitehybrid", "lfm2moe", "olmoe") ||
        (m.totalParams.contains("MoE", ignoreCase = true) &&
            (m.activeParams.contains("1.0B") || m.activeParams.contains("1.3B") || m.activeParams.contains("1.5B"))))
    if (isFastMoe && m.quantization.contains("Q4", ignoreCase = true)) return true
    // 3) Compact <= 2.15 GB Q4_K_M models (3B class)
    return m.expectedSizeBytes in 1L..2_150_000_000L
}

private fun fastSpeedRank(m: ModelEntry): Long {
    // Rank 0: NPU Hexagon v75 (<= 1.25 GB), ordered smallest/fastest first
    if (m.expectedSizeBytes in 1L..1_250_000_000L) {
        return m.expectedSizeBytes
    }
    // Rank 1: Fast Q4_K_M MoEs (~1.0-1.5B active -> 20-27.5 tok/s)
    val isFastMoe = m.architecture in setOf("granitehybrid", "lfm2moe", "olmoe")
    if (isFastMoe) {
        return 2_000_000_000L + m.expectedSizeBytes
    }
    // Rank 2: Compact 3B Q4_K_M models
    return 10_000_000_000L + m.expectedSizeBytes
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "—"
    val gb = bytes / 1_000_000_000.0
    if (gb >= 1.0) return String.format("%.2f GB", gb)
    val mb = bytes / 1_000_000.0
    return String.format("%.1f MB", mb)
}
