package com.alpha.repairaudit.ui.auth

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * CompositionLocal notifying [AuthLifecycleManager] immediately before an in-app screen
 * opens an Android system picker, runtime permission prompt, or Settings activity so
 * brief returns are not misclassified as leaving the application.
 */
val LocalExternalSystemFlowNotifier = staticCompositionLocalOf<() -> Unit> { {} }
