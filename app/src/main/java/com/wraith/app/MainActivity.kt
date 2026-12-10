package com.wraith.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class Device(
    val ip: String,
    val mac: String,
    val role: String,      // "Device", "Gateway" or "This device"
    val status: String = "Idle",
    val ports: List<OpenPort>? = null,
) {
    /** Only ordinary devices may be selected or attacked. The gateway and this phone never are. */
    val targetable: Boolean get() = role == "Device"
}

/** All app state and actions. Mutations happen on the main thread. */
class AppModel(private val context: Context) {
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var rooted by mutableStateOf<Boolean?>(null); private set
    var helper: File? = null; private set
    var lan by mutableStateOf<Lan?>(null); private set
    var gwMac by mutableStateOf<String?>(null); private set
    val devices = mutableStateListOf<Device>()
    val selected = mutableStateListOf<String>()
    val console = mutableStateListOf<String>()
    var scanning by mutableStateOf(false); private set
    var attacking by mutableStateOf(false); private set
    var portScanningIp by mutableStateOf<String?>(null); private set
    var ppm by mutableFloatStateOf(6f)
    var authorized by mutableStateOf(false)
    var confirming by mutableStateOf(false)
    var portResultIp by mutableStateOf<String?>(null)

    private var spoofer: Spoofer? = null

    fun log(msg: String) {
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        console.add("$time  $msg")
        if (console.size > 500) console.removeAt(0)
    }

    fun clearConsole() {
        console.clear()
    }

    private var rootCheckRunning = false

    /** Runs once at startup. Later calls are ignored once root is granted. */
    fun init() {
        if (rooted != true && !rootCheckRunning) requestRoot()
    }

    /** Asks the root manager (Magisk, KernelSU) for root by running `su`. Shows its prompt if needed. */
    fun requestRoot() {
        if (rootCheckRunning) return
        rootCheckRunning = true
        scope.launch {
            rooted = null
            log("Requesting root access. Approve the prompt in your root manager if it appears.")
            rooted = withContext(Dispatchers.IO) { Root.isRooted() }
            rootCheckRunning = false
            if (rooted != true) {
                log("Root was not granted. Tap Request root access to try again.")
                return@launch
            }
            try {
                helper = withContext(Dispatchers.IO) { Root.installHelper(context) }
            } catch (e: Exception) {
                log("Could not install the ARP helper: ${e.message}")
                return@launch
            }
            log("Root granted. ARP helper installed.")
            refreshLan()
        }
    }

    fun refreshLan() {
        scope.launch {
            try {
                lan = withContext(Dispatchers.IO) { LanInfo.detect() }
                gwMac = lan?.gwMac
                log("Network: ${lan?.iface}, ${lan?.myIp}/${lan?.prefix}, gateway ${lan?.gwIp}")
            } catch (e: Exception) {
                log("Network detection failed: ${e.message}")
            }
        }
    }

    fun scan() {
        val l = lan ?: return log("No network detected yet.")
        val h = helper ?: return
        if (scanning || attacking) return
        scope.launch {
            scanning = true
            log("Scanning ${l.myIp.substringBeforeLast('.')}.0/${l.prefix} with ARP...")
            try {
                val found = LanScan.arpScan(h, l)
                devices.clear()
                selected.clear()
                found.forEach { (ip, mac) ->
                    val role = when (ip) {
                        l.gwIp -> "Gateway"
                        l.myIp -> "This device"
                        else -> "Device"
                    }
                    devices.add(Device(ip, mac, role))
                    if (role == "Gateway") gwMac = mac
                }
                if (gwMac == null) gwMac = l.gwMac
                log("Found ${found.size} host(s).")
            } catch (e: Exception) {
                log("Scan failed: ${e.message}")
            } finally {
                scanning = false
            }
        }
    }

    /** Selects every targetable device, or clears the selection if all are already selected. */
    fun toggleSelectAll() {
        if (attacking) return
        val targets = devices.filter { it.targetable }.map { it.ip }
        if (targets.isEmpty()) return
        if (selected.containsAll(targets)) selected.clear()
        else {
            selected.clear()
            selected.addAll(targets)
        }
    }

    fun toggleSelect(ip: String) {
        if (attacking) return
        val d = devices.firstOrNull { it.ip == ip } ?: return
        if (!d.targetable) return
        if (ip in selected) selected.remove(ip) else selected.add(ip)
    }

    fun portScan(ip: String) {
        if (portScanningIp != null || attacking) return
        scope.launch {
            portScanningIp = ip
            log("Port scanning $ip (${PortScan.PORTS.size} ports)...")
            try {
                val open = PortScan.scan(ip)
                updateDevice(ip) { it.copy(ports = open) }
                portResultIp = ip
                log("$ip: ${open.size} open port(s).")
            } catch (e: Exception) {
                log("Port scan failed: ${e.message}")
            } finally {
                portScanningIp = null
            }
        }
    }

    fun startSpoof() {
        confirming = false
        val l = lan ?: return
        val h = helper ?: return
        val gw = gwMac ?: return log("Gateway MAC unknown. Scan first.")
        if (!authorized) return log("Tick the authorization box first.")
        val targets = selected.toList()
            .mapNotNull { ip -> devices.firstOrNull { it.ip == ip } }
            .filter { it.targetable }
        if (targets.isEmpty()) return log("Select at least one device.")

        spoofer = Spoofer(h, l, scope, onLog = { log("helper: $it") }, onExit = { code ->
            attacking = false
            devices.indices.forEach { i ->
                if (devices[i].status == "Spoofing") devices[i] = devices[i].copy(status = "Restored")
            }
            log(if (code == 0) "Stopped. Targets restored." else "Helper exited with code $code.")
            spoofer = null
        })
        attacking = true
        targets.forEach { t ->
            updateDevice(t.ip) { it.copy(status = "Spoofing") }
        }
        log("Spoofing ${targets.size} device(s) at ${ppm.toInt()} packets/min.")
        spoofer?.start(targets.map { it.ip to it.mac }, gw, ppm.toInt())
    }

    fun stopSpoof() {
        if (!attacking) return
        log("Stopping: restoring targets...")
        spoofer?.stop()
    }

    fun shutdown() {
        spoofer?.stop()
        scope.cancel()
    }

    private fun updateDevice(ip: String, change: (Device) -> Device) {
        val i = devices.indexOfFirst { it.ip == ip }
        if (i >= 0) devices[i] = change(devices[i])
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var model: AppModel

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        model = AppModel(applicationContext)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                WraithScreen(model)
            }
        }
    }

    override fun onDestroy() {
        // Restore any targets before the app goes away.
        if (isFinishing) model.shutdown()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WraithScreen(model: AppModel) {
    LaunchedEffect(Unit) { model.init() }
    var showAbout by remember { mutableStateOf(false) }

    if (showAbout) {
        AboutScreen(onBack = { showAbout = false })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Wraith") },
                actions = {
                    TextButton(onClick = { showAbout = true }) { Text("About") }
                    Text(
                        text = when (model.rooted) {
                            true -> "ROOT"
                            false -> "NO ROOT"
                            null -> "..."
                        },
                        modifier = Modifier.padding(end = 16.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
            )
        },
    ) { padding ->
        when (model.rooted) {
            null -> Centered(padding) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Waiting for root access...", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "If your root manager shows a prompt, approve it for Wraith.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            false -> Centered(padding) {
                Text(
                    "Wraith only runs on rooted devices.",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Tap the button below. Your root manager (Magisk or KernelSU) will ask whether to grant root to Wraith. Choose Grant, and tick remember if you want to skip the prompt next time.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { model.requestRoot() }) { Text("Request root access") }
            }
            true -> MainContent(model, padding)
        }
    }

    if (model.confirming) {
        AlertDialog(
            onDismissRequest = { model.confirming = false },
            title = { Text("Start spoofing?") },
            text = {
                Text(
                    "These devices will lose network access until you stop:\n\n" +
                        model.selected.joinToString("\n") { ip ->
                            "$ip  ${model.devices.firstOrNull { it.ip == ip }?.mac ?: ""}"
                        } +
                        "\n\nRate: ${model.ppm.toInt()} packets/min.",
                )
            },
            confirmButton = { TextButton(onClick = { model.startSpoof() }) { Text("Start") } },
            dismissButton = { TextButton(onClick = { model.confirming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Centered(padding: androidx.compose.foundation.layout.PaddingValues, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun MainContent(model: AppModel, padding: androidx.compose.foundation.layout.PaddingValues) {
    val l = model.lan
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    if (l == null) "No network detected" else "${l.iface}  ${l.myIp}/${l.prefix}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "Gateway ${l?.gwIp ?: "-"}  MAC ${model.gwMac ?: "unresolved"}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { model.scan() },
                        enabled = !model.scanning && !model.attacking && model.lan != null,
                    ) { Text(if (model.scanning) "Scanning..." else "Scan") }
                    OutlinedButton(onClick = { model.refreshLan() }, enabled = !model.attacking) {
                        Text("Refresh network")
                    }
                }
            }
        }

        val targetable = model.devices.filter { it.targetable }
        val allSelected = targetable.isNotEmpty() && model.selected.containsAll(targetable.map { it.ip })
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Devices (${model.devices.size})  ·  ${model.selected.size} selected",
                style = MaterialTheme.typography.titleSmall,
            )
            if (targetable.isNotEmpty()) {
                TextButton(
                    onClick = { model.toggleSelectAll() },
                    enabled = !model.attacking,
                ) { Text(if (allSelected) "Clear all" else "Select all") }
            }
        }
        if (model.devices.isEmpty()) {
            Text("Press Scan to find devices on this network.", style = MaterialTheme.typography.bodyMedium)
        }
        model.devices.forEach { d ->
            DeviceRow(model, d)
        }

        model.portResultIp?.let { ip ->
            val device = model.devices.firstOrNull { it.ip == ip }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Open ports on $ip", style = MaterialTheme.typography.titleSmall)
                    val open = device?.ports.orEmpty()
                    if (open.isEmpty()) {
                        Text("None of the ${PortScan.PORTS.size} checked ports answered.")
                    } else {
                        open.forEach { Text("${it.port}/tcp  ${it.service}", fontFamily = FontFamily.Monospace) }
                    }
                    TextButton(onClick = { model.portResultIp = null }) { Text("Close") }
                }
            }
        }

        AttackCard(model)
        ConsoleCard(model)
    }
}

@Composable
private fun DeviceRow(model: AppModel, d: Device) {
    val isSelected = d.ip in model.selected
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { model.toggleSelect(d.ip) },
                enabled = d.targetable && !model.attacking,
            )
            Column(Modifier.weight(1f)) {
                Text(d.ip, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                Text(d.mac, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Text(
                    buildString {
                        append(if (d.targetable) d.status else "${d.role} (protected)")
                        d.ports?.let { append("  ·  ${it.size} open port(s)") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(
                onClick = { model.portScan(d.ip) },
                enabled = model.portScanningIp == null && !model.attacking,
            ) {
                Text(if (model.portScanningIp == d.ip) "Scanning..." else "Ports")
            }
        }
    }
}

@Composable
private fun AttackCard(model: AppModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ARP spoofing", style = MaterialTheme.typography.titleSmall)
            Text(
                "Packets per minute: ${model.ppm.toInt()}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = model.ppm,
                onValueChange = { model.ppm = it },
                valueRange = 1f..60f,
                enabled = !model.attacking,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = model.authorized,
                    onCheckedChange = { model.authorized = it },
                    enabled = !model.attacking,
                )
                Text("I own this network or have written authorization to test it.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { model.confirming = true },
                    enabled = !model.attacking && model.authorized && model.selected.isNotEmpty() && model.gwMac != null,
                ) { Text("Start spoofing") }
                OutlinedButton(onClick = { model.stopSpoof() }, enabled = model.attacking) {
                    Text("Stop and restore")
                }
            }
            if (model.attacking) {
                Text("Attack running.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ConsoleCard(model: AppModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Console", style = MaterialTheme.typography.titleSmall)
                TextButton(
                    onClick = { model.clearConsole() },
                    enabled = model.console.isNotEmpty(),
                ) { Text("Clear") }
            }
            model.console.takeLast(200).forEach {
                Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}
