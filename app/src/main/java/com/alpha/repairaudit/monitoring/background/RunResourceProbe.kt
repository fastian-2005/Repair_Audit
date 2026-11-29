package com.alpha.repairaudit.monitoring.background

import android.os.Debug
import android.os.Process

/** Process-wide samples; they do not establish a true peak or measure this worker alone. */
interface RunResourceProbe {
    /** Process CPU time in ms (monotonic). */
    fun cpuTimeMillis(): Long
    /** Process memory in bytes at this instant. */
    fun memoryBytes(): Long
}

/** Android process-wide samples, not a true peak and not attributable to the worker alone. */
class AndroidRunResourceProbe : RunResourceProbe {
    override fun cpuTimeMillis(): Long = Process.getElapsedCpuTime()

    override fun memoryBytes(): Long {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        return info.totalPss.toLong() * 1024L
    }
}
