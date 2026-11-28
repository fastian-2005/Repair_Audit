
package com.alpha.repairaudit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.alpha.repairaudit.data.local.entity.SessionEntity
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.ui.theme.RepairAuditTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val testSessionId = "room-persistence-test"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = AppContainer(applicationContext)
        val dao = container.sessionDao

        setContent {
            RepairAuditTheme {
                var result by remember {
                    mutableStateOf("Room persistence test")
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text("Room Database Test")

                    Button(onClick = {
                        lifecycleScope.launch {
                            result = try {
                                withContext(Dispatchers.IO) {
                                    val existing = dao.get(testSessionId)

                                    if (existing == null) {
                                        val now = System.currentTimeMillis()

                                        dao.insert(
                                            SessionEntity(
                                                id = testSessionId,
                                                status = "PREPARING",
                                                createdAt = now,
                                                startedAt = null,
                                                endedAt = null,
                                                configurationJson = "{}",
                                                deviceObservationId = null,
                                                initialPermissionSnapshotId = null,
                                                baselineScanId = null,
                                                finalScanId = null,
                                                reportId = null,
                                                failureReason = null,
                                                finalScanRequestedAt = null
                                            )
                                        )
                                    }

                                    dao.get(testSessionId)
                                        ?.let { "SAVED: ${it.id}" }
                                        ?: "ERROR: Session not found"
                                }
                            } catch (e: Exception) {
                                "ERROR: ${e.message}"
                            }
                        }
                    }) {
                        Text("Save Test Session")
                    }

                    Button(onClick = {
                        lifecycleScope.launch {
                            result = try {
                                withContext(Dispatchers.IO) {
                                    val session = dao.get(testSessionId)
                                    session?.let {
                                        "FOUND: ${it.id}\nStatus: ${it.status}"
                                    } ?: "NOT FOUND"
                                }
                            } catch (e: Exception) {
                                "ERROR: ${e.message}"
                            }
                        }
                    }) {
                        Text("Load Saved Session")
                    }

                    Text(result)
                }
            }
        }
    }
}
