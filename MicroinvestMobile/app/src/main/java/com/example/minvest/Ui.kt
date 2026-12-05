package com.example.minvest

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("←") } },
                actions = actions,
            )
        },
        content = content,
    )
}

private val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)

// ----------------------------------------------------------------- ГЛАВНАЯ
@Composable
fun HomeScreen(cfg: DbConfig, go: (String) -> Unit) {
    Page("Microinvest Mobile", null) { pad ->
        Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (cfg.server.isBlank()) "База не настроена" else "Сервер: ${cfg.server}  •  БД: ${cfg.database}")
            val ok = cfg.server.isNotBlank()
            Button(onClick = { go("revision") }, enabled = ok, modifier = Modifier.fillMaxWidth()) { Text("Ревизия товара") }
            Button(onClick = { go("receipt") }, enabled = ok, modifier = Modifier.fillMaxWidth()) { Text("Приход товара") }
            OutlinedButton(onClick = { go("settings") }, modifier = Modifier.fillMaxWidth()) { Text("Подключение к базе") }
            OutlinedButton(onClick = { go("inspect") }, enabled = ok, modifier = Modifier.fillMaxWidth()) { Text("Структура БД (диагностика)") }
        }
    }
}

// --------------------------------------------------------------- НАСТРОЙКИ
@Composable
fun SettingsScreen(cfg: DbConfig, onSave: (DbConfig) -> Unit, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(cfg.type) }
    var server by remember { mutableStateOf(cfg.server) }
    var user by remember { mutableStateOf(cfg.user) }
    var pass by remember { mutableStateOf(cfg.password) }
    var db by remember { mutableStateOf(cfg.database) }
    var objectId by remember { mutableStateOf(cfg.objectId.toString()) }
    var operatorId by remember { mutableStateOf(cfg.operatorId.toString()) }
    var partnerId by remember { mutableStateOf(cfg.partnerId.toString()) }
    var menu by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun current() = DbConfig(
        type, server, user, pass, db,
        objectId.toIntOrNull() ?: 1, operatorId.toIntOrNull() ?: 1, partnerId.toIntOrNull() ?: 0,
    )

    Page("Подключение к базе", back) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) { Text("Тип базы: $type  ▾") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("MS SQL Server") }, onClick = { type = "MS SQL Server"; menu = false })
                    DropdownMenuItem(text = { Text("MySQL (пока не поддерживается)") }, onClick = { menu = false }, enabled = false)
                    DropdownMenuItem(text = { Text("Access (пока не поддерживается)") }, onClick = { menu = false }, enabled = false)
                }
            }
            OutlinedTextField(server, { server = it }, label = { Text("Сервер (IP, IP:порт или IP\\ИМЯ_ЭКЗЕМПЛЯРА)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(user, { user = it }, label = { Text("Имя пользователя") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pass, { pass = it }, label = { Text("Пароль") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(db, { db = it }, label = { Text("Название БД") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Для прихода", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(objectId, { objectId = it }, label = { Text("ID склада") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(operatorId, { operatorId = it }, label = { Text("ID оператора") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(partnerId, { partnerId = it }, label = { Text("ID поставщ.") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    busy = true; msg = "Подключаюсь…"
                    scope.launch {
                        val r = io { Repo(current()).test() }
                        busy = false
                        msg = r.fold({ "Успешно: $it" }, { "Ошибка: ${it.message ?: it}" })
                    }
                }) { Text("Проверить") }
                Button(onClick = { onSave(current()) }) { Text("Сохранить") }
            }
            msg?.let { Text(it) }
        }
    }
}

// ------------------------------------------------------------------ ПОИСК
@Composable
fun ProductSearch(repo: Repo, modifier: Modifier = Modifier, itemContent: @Composable (Product) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Product>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }

    fun run(q: String) {
        if (q.isBlank()) return
        busy = true; error = null
        scope.launch {
            val r = io { repo.search(q) }
            busy = false
            r.onSuccess { found = it; if (it.isEmpty()) error = "Ничего не найдено" }
                .onFailure { error = it.message ?: it.toString() }
        }
    }

    if (scanning) ScannerDialog(
        onResult = { scanning = false; query = it; run(it) },
        onClose = { scanning = false },
    )

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f), singleLine = true,
                label = { Text("Название, код или штрихкод") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { run(query) }),
            )
            Button(onClick = { scanning = true }) { Text("Скан") }
        }
        Spacer(Modifier.height(8.dp))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn { items(found, key = { it.id }) { itemContent(it) } }
    }
}

// ----------------------------------------------------------------- РЕВИЗИЯ
@Composable
fun RevisionScreen(repo: Repo, back: () -> Unit) {
    val counted = remember { mutableStateMapOf<Int, String>() }
    Page("Ревизия", back) { pad ->
        ProductSearch(repo, Modifier.padding(pad).padding(12.dp)) { p ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text("Код: ${p.code ?: "—"}   ШК: ${p.barcode ?: "—"}")
                    Text("В базе: ${fmt(p.stock)} ${p.measure ?: ""}", style = MaterialTheme.typography.titleLarge)
                    Text("Закуп: ${fmt(p.priceIn)}   Продажа: ${fmt(p.priceOut)}")
                    OutlinedTextField(
                        value = counted[p.id] ?: "", onValueChange = { counted[p.id] = it },
                        label = { Text("Фактически посчитано") }, singleLine = true,
                        keyboardOptions = decimal, modifier = Modifier.fillMaxWidth(),
                    )
                    counted[p.id].num()?.let { Text("Разница: ${fmt(it - p.stock)}") }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ ПРИХОД
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptScreen(repo: Repo, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cart = remember { mutableStateListOf<ReceiptLine>() }
    var selected by remember { mutableStateOf<Product?>(null) }
    var showCart by remember { mutableStateOf(false) }
    var dryRun by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    var qty by remember { mutableStateOf("") }
    var priceIn by remember { mutableStateOf("") }
    var markup by remember { mutableStateOf("") }
    var priceOut by remember { mutableStateOf("") }

    fun recalc() {
        val pi = priceIn.num(); val m = markup.num()
        if (pi != null && m != null) priceOut = fmt(pi * (1 + m / 100))
    }

    fun doPost() {
        busy = true; status = null
        val lines = cart.toList()
        scope.launch {
            val r = io { repo.postReceipt(lines, dryRun) }
            busy = false
            r.onSuccess { status = it; if (!dryRun) cart.clear() }
                .onFailure { status = "Ошибка (откат, в базе ничего не изменено): ${it.message ?: it}" }
        }
    }

    BackHandler(enabled = selected != null || showCart) {
        if (selected != null) selected = null else showCart = false
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Записать приход в базу?") },
        text = { Text("Данные будут записаны в рабочую базу. Убедитесь, что есть резервная копия.") },
        confirmButton = { TextButton(onClick = { confirm = false; doPost() }) { Text("Записать") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )

    Page(
        "Приход", { if (selected != null) selected = null else if (showCart) showCart = false else back() },
        actions = { TextButton(onClick = { showCart = true; selected = null }) { Text("Список (${cart.size})") } },
    ) { pad ->
        val p = selected
        when {
            showCart -> Column(Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cart.isEmpty()) Text("Список пуст")
                cart.forEachIndexed { i, l ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(l.product.name, style = MaterialTheme.typography.titleSmall)
                                Text("${fmt(l.qty)} × закуп ${fmt(l.priceIn)} → продажа ${fmt(l.priceOut)}")
                            }
                            TextButton(onClick = { cart.removeAt(i) }) { Text("✕") }
                        }
                    }
                }
                Text("Сумма закупки: ${fmt(cart.sumOf { it.qty * it.priceIn })}", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = dryRun, onCheckedChange = { dryRun = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Пробный режим (ничего не записывать)")
                }
                Button(
                    enabled = cart.isNotEmpty() && !busy,
                    onClick = { if (dryRun) doPost() else confirm = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (dryRun) "Проверить приход" else "Записать приход в базу") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
            }

            p == null -> ProductSearch(repo, Modifier.padding(pad).padding(12.dp)) { prod ->
                Card(
                    onClick = {
                        selected = prod; qty = ""; markup = ""
                        priceIn = fmt(prod.priceIn); priceOut = fmt(prod.priceOut)
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(prod.name, style = MaterialTheme.typography.titleMedium)
                        Text("В базе: ${fmt(prod.stock)} ${prod.measure ?: ""}   Закуп: ${fmt(prod.priceIn)}   Продажа: ${fmt(prod.priceOut)}")
                    }
                }
            }

            else -> Column(Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleLarge)
                Text("Сейчас в базе: ${fmt(p.stock)} ${p.measure ?: ""}   Текущая цена продажи: ${fmt(p.priceOut)}")
                OutlinedTextField(qty, { qty = it }, label = { Text("Количество привезено") }, singleLine = true, keyboardOptions = decimal, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(priceIn, { priceIn = it; recalc() }, label = { Text("Приходная цена") }, singleLine = true, keyboardOptions = decimal, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(markup, { markup = it; recalc() }, label = { Text("Наценка, % (необязательно)") }, singleLine = true, keyboardOptions = decimal, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(priceOut, { priceOut = it; markup = "" }, label = { Text("Цена продажи") }, singleLine = true, keyboardOptions = decimal, modifier = Modifier.fillMaxWidth())
                val ok = (qty.num() ?: 0.0) > 0 && priceIn.num() != null && priceOut.num() != null
                Button(
                    enabled = ok,
                    onClick = {
                        cart += ReceiptLine(p, qty.num()!!, priceIn.num()!!, priceOut.num()!!)
                        selected = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Добавить в приход") }
            }
        }
    }
}

// ------------------------------------------------------------ ДИАГНОСТИКА
@Composable
fun InspectScreen(repo: Repo, back: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("Загрузка…") }
    LaunchedEffect(Unit) {
        text = io { repo.inspect() }.fold({ it }, { "Ошибка: ${it.message ?: it}" })
    }
    Page(
        "Структура БД", back,
        actions = {
            TextButton(onClick = {
                val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                ctx.startActivity(Intent.createChooser(i, "Отправить"))
            }) { Text("Поделиться") }
        },
    ) { pad ->
        SelectionContainer {
            Text(text, Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall)
        }
    }
}
