package io.github.openwarpkit.warpscout.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.openwarpkit.warpscout.core.ExpertScanOptions
import io.github.openwarpkit.warpscout.core.OperationRequest
import io.github.openwarpkit.warpscout.core.ScanPreset
import io.github.openwarpkit.warpscout.core.resolveScanOptions
import io.github.openwarpkit.warpscout.data.NexWayClient
import io.github.openwarpkit.warpscout.data.NexWayPendingScan
import io.github.openwarpkit.warpscout.data.NexWayStore
import io.github.openwarpkit.warpscout.ui.AppViewModel
import io.github.openwarpkit.warpscout.ui.components.LocalNavigationOverlayHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * NexWay fork screen (Persian): scan on this phone's own connection
 * and push the best endpoints straight into @NexWayBot. The scan
 * itself is the stock WarpScout engine (AmneziaWG 3.1 / MASQUE);
 * when it finishes, the app uploads the top working+durable
 * endpoints automatically (see the completion effect in
 * WarpScoutApp) and the bot confirms in Telegram.
 */
@Composable
fun NexWayScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val store = remember { NexWayStore(context) }
    val scope = rememberCoroutineScope()
    val operation by viewModel.operation.collectAsStateWithLifecycle()

    var server by rememberSaveable { mutableStateOf(store.server) }
    var tokenInput by remember { mutableStateOf("") }
    var hasToken by rememberSaveable { mutableStateOf(store.hasToken()) }
    var statusText by rememberSaveable { mutableStateOf(store.lastResult) }
    var busy by remember { mutableStateOf(false) }

    var protocol by rememberSaveable { mutableStateOf("awg31") }
    var presetId by rememberSaveable { mutableStateOf(ScanPreset.Durable.id) }
    var topN by rememberSaveable { mutableStateOf(10) }
    var mode by rememberSaveable { mutableStateOf("replace") }
    var confirmDeleteKind by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(operation.running) {
        if (!operation.running && store.lastResult.isNotBlank()) statusText = store.lastResult
    }

    fun kindOf(p: String) = if (p == "awg31") "amnezia" else "masque"
    fun kindLabel(kind: String) = if (kind == "amnezia") "Amnezia" else "MASQUE"

    fun testConnection() {
        if (tokenInput.isNotBlank()) {
            store.saveToken(tokenInput)
            tokenInput = ""
            hasToken = true
        }
        store.server = server
        busy = true
        scope.launch {
            statusText = withContext(Dispatchers.IO) {
                runCatching {
                    val (masque, amnezia) = NexWayClient.status(store.server, store.token())
                    "✅ وصل شد. الان داخل ربات: $masque اندپوینت MASQUE و $amnezia اندپوینت Amnezia هست."
                }.getOrElse { "❌ ${it.message}" }
            }
            store.lastResult = statusText
            busy = false
        }
    }

    fun startScan() {
        if (operation.running) return
        if (!store.hasToken()) {
            statusText = "❌ اول توکن اتصال را وارد و ذخیره کن."
            return
        }
        val preset = ScanPreset.entries.firstOrNull { it.id == presetId } ?: ScanPreset.Durable
        val resolved = resolveScanOptions(
            preset = preset,
            expertEnabled = true,
            expert = ExpertScanOptions(protocol = protocol, jobs = 16)
        )
        val payload = JSONObject()
            .put("protocol", resolved.protocol)
            .put("innerProtocol", resolved.innerProtocol)
            .put("ipv6", resolved.ipv6)
            .put("port", resolved.port)
            .put("timeoutSec", resolved.timeoutSec)
            .put("jobs", resolved.jobs)
            .put("samplePerSubnet", resolved.samplePerSubnet)
            .put("full", resolved.full)
            .put("tunnelPingCount", resolved.tunnelPingCount)
            .put("customTarget", resolved.customTarget)
            .put("awgJunkCount", resolved.awgJunkCount)
            .put("awgJunkMin", resolved.awgJunkMin)
            .put("awgJunkMax", resolved.awgJunkMax)
            .put("awgI1", resolved.awgI1)
            .put("awgAutoI1", resolved.awgAutoI1)
            .put("masqueSni", resolved.masqueSni)
            .put("masqueAttempts", resolved.masqueAttempts)
            .put("includeNodes", JSONArray(resolved.includeNodes))
            .put("includeCountries", JSONArray(resolved.includeCountries))
            .put("mtu", resolved.mtu)
            .put("dns", JSONArray(resolved.dns))
            .put("speedTest", resolved.speedTest)
            .put("checkTelegram", resolved.checkTelegram)
            .put("bestBy", resolved.bestBy)
            .put("sweepPorts", resolved.sweepPorts)
            .put("pingTarget", resolved.pingTarget)
            .put("throughEndpoint", resolved.throughEndpoint)
            .toString()
        store.savePending(
            NexWayPendingScan(
                kind = kindOf(protocol),
                protocol = protocol,
                mode = mode,
                topN = topN,
                startedAt = System.currentTimeMillis()
            )
        )
        val started = viewModel.start(OperationRequest("scan", payload, preset.id, resolved.protocol))
        statusText = if (started) {
            "🔎 اسکن ${kindLabel(kindOf(protocol))} شروع شد؛ وقتی تمام شود، $topN اندپوینت برتر خودکار به ربات فرستاده می‌شود."
        } else {
            store.clearPending()
            "❌ اسکن شروع نشد؛ شاید عملیات دیگری در حال اجراست."
        }
        store.lastResult = statusText
    }

    fun deleteAll(kind: String) {
        busy = true
        scope.launch {
            statusText = withContext(Dispatchers.IO) {
                runCatching {
                    val deleted = NexWayClient.deleteAll(store.server, store.token(), kind)
                    "🗑 هر $deleted اندپوینت ${kindLabel(kind)} از ربات حذف شد."
                }.getOrElse { "❌ ${it.message}" }
            }
            store.lastResult = statusText
            busy = false
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .padding(bottom = LocalNavigationOverlayHeight.current),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("ربات NexWay 🤖", style = MaterialTheme.typography.headlineSmall)
            Text(
                "با اینترنت همین گوشی اسکن کن؛ اندپوینت‌های سالم مستقیم داخل ربات ثبت می‌شوند و قدیمی‌ها را هم می‌توانی از همین‌جا پاک کنی.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("اتصال به ربات", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = server, onValueChange = { server = it },
                        label = { Text("آدرس سرور ربات") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tokenInput, onValueChange = { tokenInput = it },
                        label = { Text(if (hasToken) "توکن تازه (اختیاری)" else "توکن اتصال") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "توکن را از داخل ربات بگیر: پنل مدیریت ← «📱 اتصال برنامه اسکنر» ← ساخت توکن. توکن روی گوشی رمزنگاری‌شده ذخیره می‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = ::testConnection, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("ذخیره و تست اتصال")
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("اسکن و ارسال به ربات", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(protocol == "awg31", { protocol = "awg31" }, label = { Text("Amnezia 3.1") })
                        FilterChip(protocol == "masque-h2", { protocol = "masque-h2" }, label = { Text("MASQUE H2") })
                        FilterChip(protocol == "masque", { protocol = "masque" }, label = { Text("MASQUE H3") })
                    }
                    Text(
                        "کانفیگ MASQUE ربات از نوع H2 است؛ برای ربات همان H2 را اسکن کن.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(presetId == "standard", { presetId = "standard" }, label = { Text("استاندارد") })
                        FilterChip(presetId == "durable", { presetId = "durable" }, label = { Text("ماندگار") })
                        FilterChip(presetId == "full", { presetId = "full" }, label = { Text("کامل") })
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("تعداد ارسالی:", style = MaterialTheme.typography.bodyMedium)
                        listOf(5, 10, 20).forEach { n ->
                            FilterChip(topN == n, { topN = n }, label = { Text("$n") })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(mode == "replace", { mode = "replace" })
                        Text("جایگزین همه قدیمی‌ها (پیشنهادی)")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(mode == "add", { mode = "add" })
                        Text("افزودن به قبلی‌ها")
                    }
                    if (operation.running) {
                        Text(
                            "⏳ ${operation.phase} · ${operation.completed}/${operation.total} · سالم تا الان: ${operation.working}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedButton(onClick = { viewModel.stop() }, modifier = Modifier.fillMaxWidth()) {
                            Text("توقف اسکن")
                        }
                    } else {
                        Button(onClick = ::startScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("شروع اسکن و ارسال خودکار به ربات")
                        }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("حذف اندپوینت‌های قدیمی ربات", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        onClick = { confirmDeleteKind = "masque" },
                        enabled = !busy && hasToken, modifier = Modifier.fillMaxWidth()
                    ) { Text("🗑 حذف همه اندپوینت‌های MASQUE") }
                    OutlinedButton(
                        onClick = { confirmDeleteKind = "amnezia" },
                        enabled = !busy && hasToken, modifier = Modifier.fillMaxWidth()
                    ) { Text("🗑 حذف همه اندپوینت‌های Amnezia") }
                }
            }

            if (statusText.isNotBlank()) {
                Card(Modifier.fillMaxWidth()) {
                    Text(statusText, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    confirmDeleteKind?.let { kind ->
        AlertDialog(
            onDismissRequest = { confirmDeleteKind = null },
            title = { Text("حذف همه اندپوینت‌های ${kindLabel(kind)}؟") },
            text = { Text("همه اندپوینت‌های ${kindLabel(kind)} داخل ربات برای همیشه حذف می‌شوند.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteKind = null
                    deleteAll(kind)
                }) { Text("بله، حذف شود") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteKind = null }) { Text("انصراف") }
            }
        )
    }
}
