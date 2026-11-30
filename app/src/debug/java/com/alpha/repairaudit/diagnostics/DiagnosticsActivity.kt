package com.alpha.repairaudit.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.monitoring.background.MonitoringServices
import com.alpha.repairaudit.monitoring.usb.UsbStateReceiver
import com.alpha.repairaudit.platform.device.AndroidDeviceInfoSource
import kotlinx.coroutines.launch
import java.util.UUID

class DiagnosticsActivity : ComponentActivity() {
    private lateinit var services: MonitoringServices
    private val usbLog = mutableStateListOf<UsbConnectionObservation>()
    private val usbReceiver by lazy {
        UsbStateReceiver(
            scope = { RecordScope.Standby },
            clock = { System.currentTimeMillis() },
            newId = { UUID.randomUUID().toString() },
            onObservation = { observation ->
                usbLog.add(0, observation)
                if (usbLog.size > 200) usbLog.removeAt(usbLog.lastIndex)
            })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        services = MonitoringServices.get(applicationContext)
        setContent {
            MaterialTheme {
                DiagnosticsScreen()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        usbReceiver.register(this)
    }

    override fun onStop() {
        usbReceiver.unregister(this)
        super.onStop()
    }

    @Composable
    private fun DiagnosticsScreen() {
        val modeState by remember { services.operatingMode.observeModeState() }.collectAsState(initial = null)
        val standbyEnabled by remember { services.operatingMode.observeStandbyEnabled() }.collectAsState(initial = null)
        val interval by remember { services.standbySettings.observeIntervalMinutes() }.collectAsState(initial = null)
        val runs by remember { services.standbyRuns.observeRuns(50) }.collectAsState(initial = emptyList())
        val gaps by remember { services.evidence.observeMonitoringGaps(RecordScope.Standby) }
            .collectAsState(initial = emptyList())
        val actions = rememberCoroutineScope()
        var capabilityResults by remember { mutableStateOf<List<CapabilityResult>>(emptyList()) }
        var commandResult by remember { mutableStateOf<String?>(null) }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("Mode", style = MaterialTheme.typography.titleLarge)
            Text(modeState?.toString() ?: "Loading mode")
            Text("Standby enabled: ${standbyEnabled?.toString() ?: "loading"}")
            Text("Interval minutes: ${interval?.toString() ?: "loading"}")
            Button(onClick = {
                actions.launch { commandResult = services.controller.startLightweightStandby().toString() }
            }) { Text("Start standby") }
            Button(onClick = {
                actions.launch { commandResult = services.controller.stopLightweightStandby().toString() }
            }) { Text("Stop standby") }
            listOf(15L, 30L, 60L).forEach { minutes ->
                Button(onClick = {
                    actions.launch {
                        services.standbySettings.setIntervalMinutes(minutes)
                        if (services.operatingMode.getModeState().mode == OperatingMode.LIGHTWEIGHT_STANDBY)
                            commandResult = services.controller.startLightweightStandby().toString()
                    }
                }) { Text("$minutes minutes") }
            }
            Button(onClick = { openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }) {
                Text("Open Usage Access settings")
            }
            Button(onClick = { openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }) {
                Text("Open battery optimization settings")
            }
            commandResult?.let { Text(it) }

            Text("Capabilities", style = MaterialTheme.typography.titleLarge)
            Button(onClick = {
                actions.launch {
                    capabilityResults = services.capabilities.checkAll(CapabilityId.entries.map { CapabilityRequest(it) })
                }
            }) { Text("Check capabilities") }
            capabilityResults.forEach { result ->
                Text("${result.capability}: ${result.status} — ${result.details}")
            }

            Text("Standby measurements", style = MaterialTheme.typography.titleLarge)
            Text("CPU and memory are process-wide samples; memory is not a true peak.")
            Text(summarize(runs).toString())
            runs.forEach { Text(runLine(it)) }
            Text("Standby gaps: ${gaps.size}")
            gaps.groupingBy { it.reason }.eachCount().forEach { (reason, count) ->
                Text("$reason: $count")
            }

            Text("USB mode flags only; this does not show whether any file was copied",
                style = MaterialTheme.typography.titleLarge)
            Button(onClick = { usbLog.clear() }) { Text("Clear") }
            usbLog.forEach { Text(usbLine(it)) }

            Button(onClick = {
                actions.launch {
                    val reportRuns = runs.toList()
                    val reportGaps = gaps.toList()
                    val reportUsb = usbLog.toList()
                    val reportInterval = services.standbySettings.getIntervalMinutes()
                    copyReport(reportRuns, reportGaps, reportUsb, reportInterval)
                }
            }) { Text("Copy report") }
        }
    }

    private fun openSettings(action: String) {
        startActivity(Intent(action))
    }

    private fun copyReport(
        runs: List<StandbyRun>,
        gaps: List<MonitoringGap>,
        observations: List<UsbConnectionObservation>,
        intervalMinutes: Long
    ) {
        val device = AndroidDeviceInfoSource(applicationContext).read()
        val battery = requireNotNull(getSystemService(BatteryManager::class.java))
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
        val report = buildString {
            appendLine("Repair Audit diagnostics")
            appendLine("Manufacturer: ${device.manufacturer}")
            appendLine("Model: ${device.model}")
            appendLine("Android: ${device.androidRelease}; SDK: ${device.sdkInt}")
            appendLine("App version: ${device.appVersionName}")
            appendLine("Interval minutes: $intervalMinutes")
            appendLine("Battery percent: ${battery?.toString() ?: "unknown"}")
            appendLine("Generated at epoch millis: ${System.currentTimeMillis()}")
            appendLine()
            appendLine(summarize(runs).toString())
            appendLine(runsToCsv(runs))
            appendLine()
            appendLine("Standby gaps: ${gaps.size}")
            gaps.forEach { appendLine(it.toString()) }
            appendLine()
            appendLine("USB mode flags only; this does not show whether any file was copied")
            observations.forEach { appendLine(usbLine(it)) }
        }
        requireNotNull(getSystemService(ClipboardManager::class.java))
            .setPrimaryClip(ClipData.newPlainText("Repair Audit diagnostics", report))
    }

    private fun runLine(run: StandbyRun): String =
        "start=${run.startedAtEpochMillis}, outcome=${run.outcome}, " +
            "delayMs=${run.delayMillis?.toString() ?: "unknown"}, " +
            "durationMs=${run.endedAtEpochMillis - run.startedAtEpochMillis}, " +
            "cpuMs=${run.cpuTimeMillis?.toString() ?: "unknown"}, " +
            "memoryBytes=${run.peakMemoryBytes?.toString() ?: "unknown"}, " +
            "events=${run.eventsCollected}, details=${run.details?.toString() ?: "none"}"

    private fun usbLine(observation: UsbConnectionObservation): String =
        "receivedAt=${observation.collectedAtEpochMillis}, state=${observation.connectionState}, " +
            "connected=${observation.usbPowerPresent?.toString() ?: "unknown"}, " +
            "configured=${observation.configured?.toString() ?: "unknown"}, " +
            "mtp=${observation.mtpEnabled?.toString() ?: "unknown"}, " +
            "ptp=${observation.ptpEnabled?.toString() ?: "unknown"}, details=${observation.details}"
}
