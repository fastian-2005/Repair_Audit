package com.alpha.repairaudit.diagnostics

import com.alpha.repairaudit.core.model.StandbyRun
import com.alpha.repairaudit.core.model.StandbyRunOutcome

data class RunSummary(
    val totalRuns: Int,
    val outcomeCounts: Map<StandbyRunOutcome, Int>,
    val avgDelayMillis: Long?,
    val maxDelayMillis: Long?,
    val avgDurationMillis: Long?,
    val maxDurationMillis: Long?,
    val avgCpuMillis: Long?,
    val maxCpuMillis: Long?,
    val maxPeakMemoryBytes: Long?,
    val totalEventsCollected: Long
)

fun summarize(runs: List<StandbyRun>): RunSummary {
    val delays = runs.mapNotNull { it.delayMillis }
    val durations = runs.map { it.endedAtEpochMillis - it.startedAtEpochMillis }
    val cpuTimes = runs.mapNotNull { it.cpuTimeMillis }
    return RunSummary(
        totalRuns = runs.size,
        outcomeCounts = StandbyRunOutcome.entries.associateWith { outcome -> runs.count { it.outcome == outcome } },
        avgDelayMillis = delays.meanOrNull(), maxDelayMillis = delays.maxOrNull(),
        avgDurationMillis = durations.meanOrNull(), maxDurationMillis = durations.maxOrNull(),
        avgCpuMillis = cpuTimes.meanOrNull(), maxCpuMillis = cpuTimes.maxOrNull(),
        maxPeakMemoryBytes = runs.mapNotNull { it.peakMemoryBytes }.maxOrNull(),
        totalEventsCollected = runs.sumOf { it.eventsCollected.toLong() })
}

private fun List<Long>.meanOrNull(): Long? = if (isEmpty()) null else sum() / size

fun runsToCsv(runs: List<StandbyRun>): String = buildList {
    add("id,scheduledAtEpochMillis,startedAtEpochMillis,endedAtEpochMillis,outcome," +
        "windowFromEpochMillis,windowToEpochMillis,eventsCollected,delayMillis,peakMemoryBytes,cpuTimeMillis,details")
    runs.sortedWith(compareBy<StandbyRun> { it.startedAtEpochMillis }.thenBy { it.id }).forEach { run ->
        add(listOf(
            csvCell(run.id), run.scheduledAtEpochMillis?.toString().orEmpty(),
            run.startedAtEpochMillis.toString(), run.endedAtEpochMillis.toString(), run.outcome.name,
            run.windowFromEpochMillis?.toString().orEmpty(), run.windowToEpochMillis?.toString().orEmpty(),
            run.eventsCollected.toString(), run.delayMillis?.toString().orEmpty(),
            run.peakMemoryBytes?.toString().orEmpty(), run.cpuTimeMillis?.toString().orEmpty(),
            csvCell(run.details, forceQuote = true)
        ).joinToString(","))
    }
}.joinToString("\n")

private fun csvCell(value: String?, forceQuote: Boolean = false): String {
    if (value == null) return ""
    return if (forceQuote || value.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
        "\"" + value.replace("\"", "\"\"") + "\""
    else value
}
