package com.alpha.repairaudit.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RepairGuide(onBack: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    androidx.activity.compose.BackHandler(enabled = page > 0) { page-- }
    val titles = listOf("Choose what to check", "Before you hand over your phone", "While your phone is being repaired", "When your phone comes back")
    val instructions = listOf(
        "Choose folders such as Documents or Downloads. Open a folder and tap Use this folder. You can also choose photos and videos.",
        "Allow the checks you want, then choose Start repair check on the home screen. Wait for the starting check to finish before handing over your phone.",
        "Repair Audit records available app activity and cable connections. Your phone may pause checks. It cannot see what someone does inside an app.",
        "Finish the repair check to compare your files. Open the report to see changes and anything the app could not check. A change alone does not show who caused it."
    )
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("YOUR REPAIR, STEP BY STEP", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(titles[page], style = MaterialTheme.typography.headlineMedium)
        LinearProgressIndicator(progress = { (page + 1) / 4f }, modifier = Modifier.fillMaxWidth())
        Text(instructions[page], style = MaterialTheme.typography.bodyLarge)
        Text("${page + 1} of 4", style = MaterialTheme.typography.labelLarge)
        Button(onClick = { if (page < 3) page++ else onNext() }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(if (page < 3) "Next" else "Continue setup")
        }
        TextButton(onClick = { if (page > 0) page-- else onBack() }) { Text("Back") }
    }
}
