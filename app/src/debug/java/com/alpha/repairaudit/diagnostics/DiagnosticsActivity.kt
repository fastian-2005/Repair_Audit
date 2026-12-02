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
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.monitoring.background.MonitoringServices
import com.alpha.repairaudit.monitoring.usb.UsbStateReceiver
import com.alpha.repairaudit.platform.device.AndroidDeviceInfoSource
import com.alpha.repairaudit.ui.components.*
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.standby.StandbyFormatters
import kotlinx.coroutines.CancellationException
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
        setContent { MaterialTheme { ChecksScreen() } }
    }

    override fun onStart() { super.onStart(); usbReceiver.register(this) }
    override fun onStop() { usbReceiver.unregister(this); super.onStop() }

    @Composable
    private fun ChecksScreen() {
        val mode by remember { services.operatingMode.observeModeState() }.collectAsState(initial = null)
        val enabled by remember { services.operatingMode.observeStandbyEnabled() }.collectAsState(initial = null)
        val interval by remember { services.standbySettings.observeIntervalMinutes() }.collectAsState(initial = null)
        val runs by remember { services.standbyRuns.observeRuns(50) }.collectAsState(initial = emptyList())
        val gaps by remember { services.evidence.observeMonitoringGaps(RecordScope.Standby) }
            .collectAsState(initial = emptyList())
        val actions = rememberCoroutineScope()
        var results by remember { mutableStateOf<List<CapabilityResult>>(emptyList()) }
        var message by remember { mutableStateOf<String?>(null) }
        fun change(block: suspend () -> String) {
            actions.launch {
                try { message = block() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { message = friendlyErrorMessage() }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("Phone checks", style = MaterialTheme.typography.titleLarge)
            Text(mode?.let { friendlyStatus(it.mode.name) } ?: "Loading checks")
            Text("Background checks: ${enabled?.let { if (it) "On" else "Off" } ?: "Loading"}")
            Text(interval?.let { "Check about every $it minutes. Your phone may delay checks." } ?: "Loading check times")
            Button(onClick = { change { commandMessage(services.controller.startLightweightStandby()) } }) {
                Text("Start background checks")
            }
            Button(onClick = { change { commandMessage(services.controller.stopLightweightStandby()) } }) {
                Text("Stop background checks")
            }
            listOf(15L, 30L, 60L).forEach { minutes ->
                Button(onClick = { change {
                    services.standbySettings.setIntervalMinutes(minutes)
                    if (services.operatingMode.getModeState().mode == OperatingMode.LIGHTWEIGHT_STANDBY)
                        commandMessage(services.controller.startLightweightStandby())
                    else "Check time saved."
                } }) { Text("About every $minutes minutes") }
            }
            Button(onClick = { openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }) { Text("Allow app activity checks") }
            Button(onClick = { openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }) { Text("Open battery settings") }
            message?.let { Text(it) }
            Text("What the app can check", style = MaterialTheme.typography.titleLarge)
            Button(onClick = { change {
                results = services.capabilities.checkAll(CapabilityId.entries.map { CapabilityRequest(it) })
                "Access checked."
            } }) { Text("Check access") }
            results.forEach { Text("${capabilityName(it.capability)}: ${friendlyStatus(it.status.name)}") }
            Text("Recent checks", style = MaterialTheme.typography.titleLarge)
            Text(runSummary(runs))
            runs.forEach { Text(runLine(it)) }
            Text("Missed checks: ${gaps.size}")
            gaps.groupingBy { it.reason }.eachCount().forEach { (reason, count) -> Text("${reason.displayName()}: $count") }
            Text("Cable connections", style = MaterialTheme.typography.titleLarge)
            Text("File sharing may be available through a cable. This does not tell us whether any files were copied.")
            Button(onClick = { usbLog.clear() }) { Text("Clear") }
            usbLog.forEach { Text(usbLine(it)) }
            Button(onClick = { change {
                copyReport(runs.toList(), gaps.toList(), usbLog.toList(), services.standbySettings.getIntervalMinutes())
                "Report copied."
            } }) { Text("Copy report") }
        }
    }

    private fun commandMessage(result: MonitoringCommandResult): String = when (result) {
        is MonitoringCommandResult.Success -> "Checks updated."
        is MonitoringCommandResult.Rejected -> "Checks could not be changed. Finish any repair check and review access, then try again."
    }

    private fun openSettings(action: String) { startActivity(Intent(action)) }

    private fun copyReport(runs: List<StandbyRun>, gaps: List<MonitoringGap>,
                           observations: List<UsbConnectionObservation>, intervalMinutes: Long) {
        val device = AndroidDeviceInfoSource(applicationContext).read()
        val battery = requireNotNull(getSystemService(BatteryManager::class.java))
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
        val report = buildString {
            appendLine("Repair Audit - phone checks")
            appendLine("Phone: ${device.manufacturer} ${device.model}")
            appendLine("Background checks: about every $intervalMinutes minutes")
            appendLine("Battery: ${battery?.let { "$it%" } ?: "Not known"}")
            appendLine("Made: ${SessionFormatters.formatTimestamp(System.currentTimeMillis())}")
            appendLine(runSummary(runs))
            runs.forEach { appendLine(runLine(it)) }
            appendLine("Missed checks: ${gaps.size}")
            gaps.forEach {
                appendLine("${it.reason.displayName()} - noticed ${SessionFormatters.formatTimestamp(it.detectedAtEpochMillis)}")
            }
            appendLine("Cable connections do not confirm that files were copied.")
            observations.forEach { appendLine(usbLine(it)) }
        }
        requireNotNull(getSystemService(ClipboardManager::class.java))
            .setPrimaryClip(ClipData.newPlainText("Repair Audit - phone checks", report))
    }

    private fun runSummary(runs: List<StandbyRun>): String {
        val summary = summarize(runs)
        return "${summary.totalRuns} recent checks; ${summary.totalEventsCollected} activity records. " +
            "Finished: ${runs.count { it.outcome == StandbyRunOutcome.COMPLETED }}; " +
            "need access: ${runs.count { it.outcome == StandbyRunOutcome.PERMISSION_MISSING }}; " +
            "could not finish: ${runs.count { it.outcome == StandbyRunOutcome.FAILED }}; " +
            "not run: ${runs.count { it.outcome == StandbyRunOutcome.SKIPPED }}."
    }

    private fun runLine(run: StandbyRun): String =
        "${SessionFormatters.formatTimestamp(run.startedAtEpochMillis)} - ${friendlyStatus(run.outcome.name)}; " +
            "took ${StandbyFormatters.formatDuration(run.endedAtEpochMillis - run.startedAtEpochMillis)}; " +
            "late by ${run.delayMillis?.let { StandbyFormatters.formatDuration(it) } ?: "not known"}; " +
            "${run.eventsCollected} activity records."

    private fun usbLine(observation: UsbConnectionObservation): String {
        val message = usbMessage(observation.connectionState, observation.mtpEnabled, observation.ptpEnabled)
        return "${SessionFormatters.formatTimestamp(observation.collectedAtEpochMillis)} - ${message.title}. ${message.description}"
    }
}
