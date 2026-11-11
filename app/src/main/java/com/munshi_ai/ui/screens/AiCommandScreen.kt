package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.munshi_ai.assistant.AssistantPromptBuilder
import com.munshi_ai.assistant.PreparedPrompt
import com.munshi_ai.command.Command
import com.munshi_ai.command.CommandController
import com.munshi_ai.command.CommandControllerResult
import com.munshi_ai.command.CommandValidator
import com.munshi_ai.command.MunshiCommandRepositoryAdapter
import com.munshi_ai.command.ValidationResult
import com.munshi_ai.data.repository.AiLogInfo
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.data.repository.AiLogEntry
import com.munshi_ai.data.repository.AiLogStatus
import com.munshi_ai.command.CommandExecution
import com.munshi_ai.experimental.ExperimentalFeatures
import com.munshi_ai.experimental.ExperimentalPreparation
import com.munshi_ai.experimental.V4Contract
import com.munshi_ai.experimental.V4Runtime
import org.json.JSONObject
import com.munshi_ai.slm.FinishReason
import com.munshi_ai.slm.MunshiSystemPrompt
import com.munshi_ai.slm.SlmConfig
import com.munshi_ai.slm.SlmEngine
import com.munshi_ai.slm.SlmOutcome
import com.munshi_ai.slm.SlmResult
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.describeCommandResult
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.formatShortDateTime
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ModelState { PREPARING, READY, UNAVAILABLE }

private data class PreviewItem(
    val title: String,
    val details: List<Pair<String, String>>,
    val status: String,
    val kind: ChipKind,
)

private sealed interface AiState {
    data object Idle : AiState
    data class Working(val stage: String) : AiState
    data class Preview(
        val rawInput: String,
        val outcome: SlmOutcome<SlmResult>,
        val modelText: String,
        val intents: String,
        val items: List<PreviewItem>,
        val experimentalToken: String? = null,
    ) : AiState
    data class Finished(val rawInput: String, val result: CommandControllerResult, val modelText: String?, val inferenceMs: Long?) : AiState
}

private fun Command.isReadOnly(): Boolean =
    this is Command.CheckStock || this is Command.CheckBalance || this is Command.SalesReport

/** Text command page: type in English or Roman Urdu, see what the assistant understood, confirm, and see the result. */
@Composable
fun AiCommandScreen(repo: MunshiRepository, nav: AppNavigator) {
    val context = LocalContext.current
    val symbol = LocalAppConfig.current.symbol
    val scope = rememberCoroutineScope()

    var experiments by remember { mutableStateOf<ExperimentalFeatures?>(null) }
    LaunchedEffect(Unit) { experiments = withContext(Dispatchers.IO) { ExperimentalFeatures.from(repo.settings.getAll()) } }
    val features = experiments
    if (features == null) { LoadingBox(); return }
    val v4Contract = remember {
        V4Contract(JSONObject(context.assets.open("slm/v4.schema.json").bufferedReader().use { it.readText() }))
    }

    // Same engine configuration as before: the model, grammar and system prompt are not changed.
    var preparedEngine by remember(features.modelEnabled) { mutableStateOf<SlmEngine?>(null) }
    LaunchedEffect(features.modelEnabled) {
        preparedEngine = withContext(Dispatchers.IO) { SlmEngine.getInstance(
            context,
            if (features.modelEnabled) V4Runtime.config(context) else SlmConfig(
                systemPrompt = MunshiSystemPrompt.SYSTEM_PROMPT,
                useExtraBufferTypes = false,
                cacheSystemPrompt = true,
                grammarAssetName = "intent.gbnf",
                guardInvalidGrammar = true,
            ),
        ) }
    }
    val engine = preparedEngine
    if (engine == null) { LoadingBox(message = "Preparing the assistant"); return }
    DisposableEffect(engine) { onDispose { engine.cancel() } }
    val controller = remember(features.modelEnabled) { CommandController(MunshiCommandRepositoryAdapter(repo), aiLog = repo.aiLog,
        modelName = if (features.modelEnabled) V4Runtime.MODEL_FILE else "munshiai.gguf") }

    var input by rememberSaveable { mutableStateOf("") }
    var includeContext by rememberSaveable { mutableStateOf(false) }
    var showPrompt by rememberSaveable { mutableStateOf(false) }
    var modelState by remember { mutableStateOf(if (engine.isLoaded) ModelState.READY else ModelState.PREPARING) }
    var modelMessage by remember { mutableStateOf("") }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<AiState>(AiState.Idle) }
    var isStopping by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf<PreparedPrompt?>(null) }
    var examples by remember { mutableStateOf(emptyList<String>()) }
    var historyKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(loadAttempt) {
        if (engine.isLoaded) {
            modelState = ModelState.READY
        } else {
            modelState = ModelState.PREPARING
            when (val loaded = withContext(Dispatchers.IO) { engine.loadModel() }) {
                is SlmOutcome.Success -> modelState = ModelState.READY
                is SlmOutcome.Failure -> {
                    modelState = ModelState.UNAVAILABLE
                    modelMessage = loaded.message
                }
            }
        }
    }
//    LaunchedEffect(historyKey) {
//        examples = withContext(Dispatchers.IO) { AssistantPromptBuilder.exampleCommands(repo) }
//    }
    // The prompt preview follows what is typed, using records from the database.
    suspend fun prepareInput(text: String): PreparedPrompt = withContext(Dispatchers.IO) {
        val base = AssistantPromptBuilder.prepare(repo, text, includeContext && !features.modelEnabled)
        if (!features.modelEnabled) base else base.copy(
            modelInput = JSONObject().put("query", text).put("context", repo.experimental.sessionContext()).toString()
                .replace("<", "\\u003c").replace(">", "\\u003e"),
            contextSentToModel = true,
        )
    }
    LaunchedEffect(input, includeContext, features.modelEnabled) {
        prepared = if (input.isBlank()) null else withContext(Dispatchers.IO) {
            prepareInput(input)
        }
    }

    val history = remember(historyKey) {
        PagedList<AiLogInfo>(pageSize = 10) { offset, limit -> repo.aiLog.listRecent(limit, offset) }
    }
    LaunchedEffect(history) { history.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, history)

    fun logAndFinish(rawInput: String, outcome: SlmOutcome<SlmResult>) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { controller.onModelOutput(rawInput, outcome) }
            val slm = (outcome as? SlmOutcome.Success)?.value
            state = AiState.Finished(rawInput, result, slm?.text, slm?.inferenceMs)
            historyKey++
        }
    }

    suspend fun finishV4(rawInput: String, slm: SlmResult, result: CommandControllerResult, intents: String? = null) {
        withContext(Dispatchers.IO) {
            repo.aiLog.record(AiLogEntry(rawCommand = rawInput,
                status = if (result is CommandControllerResult.Success) AiLogStatus.SUCCESS else AiLogStatus.VALIDATION_FAILED,
                modelName = V4Runtime.MODEL_FILE, modelOutput = slm.text, parsedIntent = intents,
                errorMessage = when (result) { is CommandControllerResult.Information -> result.lines.joinToString("; "); is CommandControllerResult.Failure -> result.message; else -> null },
                inferenceLatencyMs = slm.inferenceMs, totalLatencyMs = slm.inferenceMs))
        }
        state = AiState.Finished(rawInput, result, slm.text, slm.inferenceMs); historyKey++
    }

    suspend fun commitV4(token: String): CommandControllerResult = withContext(Dispatchers.IO) {
        when (val r = repo.experimental.commit(token)) {
            is RepoResult.Success -> CommandControllerResult.Success(listOf(CommandExecution("v4", r.data)))
            is RepoResult.Failure -> CommandControllerResult.Information("Nothing changed", listOf(r.message))
        }
    }

    fun analyze() {
        val text = input.trim()
        if (text.isEmpty()) return
        scope.launch {
            isStopping = false
            state = AiState.Working("Reading your shop records")
            val ready = prepareInput(text)
            prepared = ready
            state = AiState.Working("Running the on-device model")
            val outcome = withContext(Dispatchers.IO) { engine.generate(ready.modelInput) }
            if (outcome is SlmOutcome.Failure) {
                isStopping = false
                // The controller turns this into a clear message and writes the AI log.
                logAndFinish(text, outcome)
                return@launch
            }
            val slm = (outcome as SlmOutcome.Success).value
            if (slm.finishReason == FinishReason.CANCELLED) {
                isStopping = false
                state = AiState.Idle
                return@launch
            }
            if (slm.finishReason == FinishReason.GRAMMAR_REJECTED) {
                logAndFinish(text, outcome)
                return@launch
            }
            if (features.modelEnabled) {
                if (slm.finishReason != FinishReason.END_OF_TEXT) {
                    finishV4(text, slm, CommandControllerResult.Information("Nothing changed", listOf("The answer did not finish. Shorten the request and try again.")))
                    return@launch
                }
                val result = try { withContext(Dispatchers.IO) { repo.experimental.prepare(slm.text, v4Contract) } }
                catch (e: Exception) {
                    finishV4(text, slm, CommandControllerResult.Information("Nothing changed", listOf(e.message ?: "The model's plan could not be validated.")))
                    return@launch
                }
                when (result) {
                    is ExperimentalPreparation.Information -> finishV4(text, slm, CommandControllerResult.Information(result.title, result.lines))
                    is ExperimentalPreparation.Ready -> {
                        val preview = result.preview
                        if (preview.readOnly) finishV4(text, slm, commitV4(preview.token), preview.intents)
                        else state = AiState.Preview(text, outcome, slm.text, preview.intents,
                            preview.lines.mapIndexed { index, line -> PreviewItem("Review ${index + 1}", listOf("Details" to line), "Ready", ChipKind.SUCCESS) }, preview.token)
                    }
                }
                return@launch
            }
            when (val validation = CommandValidator.validate(slm.text)) {
                is ValidationResult.Invalid -> logAndFinish(text, outcome)
                is ValidationResult.Valid -> {
                    val commands = validation.commands
                    if (commands.isEmpty() || commands.all { it.isReadOnly() }) {
                        // Nothing is written by these commands, so they run straight away.
                        logAndFinish(text, outcome)
                    } else {
                        val items = withContext(Dispatchers.IO) { commands.map { buildPreview(repo, it, symbol) } }
                        state = AiState.Preview(text, outcome, slm.text, commands.joinToString(",") { it.name }, items)
                    }
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AppHeader(
                title = "AI assistant",
                subtitle = "Type a command in English or Roman Urdu",
                onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
            )
        }

        item {
            when (modelState) {
                ModelState.PREPARING -> NoticeCard(
                    message = "Loading the on-device model. This can take a little while the first time.",
                    title = "Preparing the assistant",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                ModelState.READY -> NoticeCard(
                    message = "Runs on this phone, without internet. Sales, payments and stock changes ask you to confirm first.",
                    title = "Assistant ready",
                    kind = ChipKind.SUCCESS,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                ModelState.UNAVAILABLE -> Column(Modifier.padding(horizontal = 16.dp)) {
                    NoticeCard(
                        message = (if (modelMessage.isBlank()) "The model could not be loaded." else modelMessage) +
                                " You can still do everything from POS, Inventory and Customers.",
                        title = "AI assistant unavailable",
                        kind = ChipKind.ERROR,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { loadAttempt++ }) { Text("Try again") }
                        TextButton(onClick = { nav.openTab(Routes.POS) }) { Text("Open POS") }
                    }
                }
            }
        }

        item {
            SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Your command") },
                        placeholder = { Text("e.g. Ali ko 2 kilo cheeni udhaar de do") },
                        minLines = 2,
                        maxLines = 5,
                        shape = RoundedCornerShape(14.dp),
                        enabled = state !is AiState.Working,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { analyze() },
                            enabled = input.isNotBlank() && modelState == ModelState.READY && state !is AiState.Working,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                            Spacer(Modifier.padding(horizontal = 4.dp))
                            Text(if (state is AiState.Working) "Working..." else "Send")
                        }
                        OutlinedButton(
                            onClick = { input = ""; state = AiState.Idle; repo.experimental.clearDraft() },
                            enabled = (input.isNotEmpty() || state !is AiState.Idle) && state !is AiState.Working,
                        ) { Text("Clear") }
                    }
                }
            }
        }

        item {
            when (val current = state) {
                is AiState.Idle -> {}
                is AiState.Working -> Column(Modifier.padding(horizontal = 16.dp)) {
                    LoadingBox(message = if (isStopping && current.stage == "Running the on-device model") "Stopping model" else current.stage)
                    TextButton(onClick = { isStopping = true; engine.cancel() }, enabled = !isStopping) { Text("Stop") }
                }
                is AiState.Preview -> PreviewCard(
                    preview = current,
                    onConfirm = {
                        scope.launch {
                            state = AiState.Working("Saving")
                            val token = current.experimentalToken
                            if (token != null) {
                                val slm = (current.outcome as SlmOutcome.Success).value
                                finishV4(current.rawInput, slm, commitV4(token), current.intents)
                                return@launch
                            }
                            val result = withContext(Dispatchers.IO) { controller.onModelOutput(current.rawInput, current.outcome) }
                            val slm = (current.outcome as? SlmOutcome.Success)?.value
                            state = AiState.Finished(current.rawInput, result, slm?.text, slm?.inferenceMs)
                            historyKey++
                        }
                    },
                    onCancel = {
                        scope.launch {
                            current.experimentalToken?.let { repo.experimental.discardPreview(it) }
                            state = AiState.Idle
                            historyKey++
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                is AiState.Finished -> ResultCard(
                    finished = current,
                    symbol = symbol,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onOpenManual = { nav.openTab(Routes.POS) },
                )
            }
        }


//        if (examples.isNotEmpty()) {
//            item {
//                Column(Modifier.padding(start = 16.dp)) {
//                    Text(
//                        "Try one of these (built from your own products and customers)",
//                        style = MaterialTheme.typography.labelLarge,
//                        color = MaterialTheme.colorScheme.onSurfaceVariant,
//                    )
//                    Spacer(Modifier.height(6.dp))
//                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 16.dp)) {
//                        items(examples) { example ->
//                            AssistChip(onClick = { input = example }, label = { Text(example) })
//                        }
//                    }
//                }
//            }
//        }

        item {
            SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Add matching shop records to the prompt", fontWeight = FontWeight.SemiBold)
                            Text(
                                if (features.modelEnabled) "The new model uses session context automatically." else "Experimental. The model was trained on plain commands, so this is off by default.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = includeContext, onCheckedChange = { includeContext = it }, enabled = !features.modelEnabled)
                    }
                    TextButton(onClick = { showPrompt = !showPrompt }) {
                        Text(if (showPrompt) "Hide prompt preview" else "Show prompt preview")
                    }
                    if (showPrompt) {
                        val current = prepared
                        if (current == null) {
                            Text(
                                "Type a command to see the prompt.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text("Sent to the model", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(current.modelInput, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "From your shop (${current.context.shopName.ifBlank { "unnamed shop" }}, ${current.context.currencyCode}): " +
                                        "${current.context.productCount} products, ${current.context.customerCount} customers, " +
                                        "${current.context.categoryNames.size} categories",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (current.contextLines.isEmpty()) {
                                Text(
                                    "No product or customer in your records matches words in this command.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text(
                                    if (current.contextSentToModel) "Matching records (included in the prompt):" else "Matching records (not sent to the model):",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                current.contextLines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Recent commands",
                subtitle = "What you asked the assistant before",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        items(history.items, key = { it.id }) { log ->
            SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(log.rawCommand, fontWeight = FontWeight.Medium)
                        Text(
                            formatShortDateTime(log.createdAt) +
                                    (log.totalLatencyMs?.let { " · ${it} ms" } ?: "") +
                                    (log.parsedIntent?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when (log.status) {
                        "SUCCESS" -> StatusChip("Done", ChipKind.SUCCESS)
                        "CANCELLED_BY_USER" -> StatusChip("Cancelled", ChipKind.INFO)
                        "PARSE_ERROR" -> StatusChip("Not understood", ChipKind.ERROR)
                        else -> StatusChip("Could not run", ChipKind.WARNING)
                    }
                }
            }
        }
        if (history.isLoading) item { LoadingBox() }
        if (history.hasLoaded && history.items.isEmpty() && !history.isLoading) {
            item {
                Text(
                    "No commands yet.",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PreviewCard(
    preview: AiState.Preview,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SurfaceCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Please check before saving", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "This is what the assistant understood. Names are checked against your records again when you confirm.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            preview.items.forEach { item ->
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(item.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            StatusChip(item.status, item.kind)
                        }
                        item.details.forEach { (label, value) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm, modifier = Modifier.weight(1f)) { Text("Confirm") }
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun ResultCard(
    finished: AiState.Finished,
    symbol: String,
    onOpenManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = describeCommandResult(finished.result, symbol)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NoticeCard(message = view.lines.joinToString("\n"), title = view.title, kind = view.kind)
        if (finished.inferenceMs != null) {
            Text(
                "Model time: ${finished.inferenceMs} ms",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (finished.result is CommandControllerResult.Failure.ModelFailed) {
            TextButton(onClick = onOpenManual) { Text("Use POS instead") }
        }
        if (finished.modelText != null) {
            Text("Raw model output", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(finished.modelText, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ----------------------------------------------------------------------------- preview building

private data class NameMatch(val label: String?, val note: String, val ok: Boolean)

private fun matchProduct(repo: MunshiRepository, name: String): NameMatch {
    val found = repo.products.listProducts(search = name, limit = 5)
    val exact = found.filter { it.name.equals(name, ignoreCase = true) }
    return when {
        exact.size == 1 -> NameMatch(exact[0].name, "${formatQuantity(exact[0].stockQuantity)} ${exact[0].unit} in stock", true)
        found.size == 1 -> NameMatch(found[0].name, "${formatQuantity(found[0].stockQuantity)} ${found[0].unit} in stock", true)
        found.isEmpty() -> NameMatch(null, "No product matches \"$name\"", false)
        else -> NameMatch(null, "Several products match: " + found.joinToString { it.name }, false)
    }
}

private fun matchCustomer(repo: MunshiRepository, name: String): NameMatch {
    val found = repo.customers.listCustomers(search = name, limit = 5)
    val exact = found.filter { it.name.equals(name, ignoreCase = true) }
    return when {
        exact.size == 1 -> NameMatch(exact[0].name, "customer found", true)
        found.size == 1 -> NameMatch(found[0].name, "customer found", true)
        found.isEmpty() -> NameMatch(null, "No customer matches \"$name\"", false)
        else -> NameMatch(null, "Several customers match: " + found.joinToString { it.name }, false)
    }
}

/** Blocking: run on Dispatchers.IO. Only reads; nothing is saved here. */
private fun buildPreview(repo: MunshiRepository, command: Command, symbol: String): PreviewItem {
    return when (command) {
        is Command.MakeSale -> {
            val product = matchProduct(repo, command.product)
            val customer = command.customer?.let { matchCustomer(repo, it) }
            val ok = product.ok && (customer?.ok ?: true)
            val details = ArrayList<Pair<String, String>>()
            details += "Product" to (product.label ?: command.product)
            details += "Quantity" to "${formatQuantity(command.quantity)} ${command.unit}"
            details += "Customer" to (command.customer?.let { customer?.label ?: it } ?: "Walk-in (cash sale)")
            val problem = if (!product.ok) product.note else if (customer != null && !customer.ok) customer.note else product.note
            details += "Check" to problem
            PreviewItem(
                title = if (command.customer != null) "Credit sale (khata)" else "Cash sale",
                details = details,
                status = if (ok) "Ready" else "Check name",
                kind = if (ok) ChipKind.SUCCESS else ChipKind.WARNING,
            )
        }
        is Command.AddProduct -> {
            val existing = repo.products.listProducts(search = command.product, limit = 3)
            val exists = existing.any { it.name.equals(command.product, ignoreCase = true) }
            PreviewItem(
                title = "Add product",
                details = listOf(
                    "Name" to command.product,
                    "Unit" to command.unit,
                    "Selling price" to formatMoney(symbol, command.sellPrice),
                    "Cost price" to formatMoney(symbol, command.costPrice),
                    "Opening stock" to formatQuantity(command.quantity),
                ),
                status = if (exists) "Already exists" else "Ready",
                kind = if (exists) ChipKind.WARNING else ChipKind.SUCCESS,
            )
        }
        is Command.RecordPayment -> {
            val customer = matchCustomer(repo, command.customer)
            PreviewItem(
                title = "Receive payment",
                details = listOf(
                    "Customer" to (customer.label ?: command.customer),
                    "Amount" to formatMoney(symbol, command.amount),
                    "Check" to customer.note,
                ),
                status = if (customer.ok) "Ready" else "Check name",
                kind = if (customer.ok) ChipKind.SUCCESS else ChipKind.WARNING,
            )
        }
        is Command.AddStock -> {
            val product = matchProduct(repo, command.product)
            PreviewItem(
                title = "Add stock",
                details = listOf(
                    "Product" to (product.label ?: command.product),
                    "Quantity" to "${formatQuantity(command.quantity)} ${command.unit}",
                    "Check" to product.note,
                ),
                status = if (product.ok) "Ready" else "Check name",
                kind = if (product.ok) ChipKind.SUCCESS else ChipKind.WARNING,
            )
        }
        is Command.CheckStock -> PreviewItem("Check stock", listOf("Product" to command.product), "Ready", ChipKind.SUCCESS)
        is Command.CheckBalance -> PreviewItem("Check balance", listOf("Customer" to command.customer), "Ready", ChipKind.SUCCESS)
        is Command.SalesReport -> PreviewItem("Sales report", listOf("Period" to command.period), "Ready", ChipKind.SUCCESS)
    }
}
