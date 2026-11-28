package com.alpha.repairaudit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.files.ui.FolderPickerViewModel
import com.alpha.repairaudit.monitoring.files.ui.SafFolderPickerScreen
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = (application as? RepairAuditApplication)?.container
            ?: AppContainer(applicationContext)
        val fileInventoryRepository = RoomFileInventoryRepository(container.database)
        val viewModel = ViewModelProvider(
            this,
            FolderPickerViewModel.Factory(this, fileInventoryRepository)
        )[FolderPickerViewModel::class.java]

        setContent {
            RepairAuditTheme {
                SafFolderPickerScreen(viewModel = viewModel)
            }
        }
    }
}
