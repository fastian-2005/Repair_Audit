package com.alpha.repairaudit.monitoring.background

import kotlinx.coroutines.sync.Mutex

class SessionScanGate {
    val mutex = Mutex()
}
