package dev.appolon.personarr.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Screen(
    val route: String,
    val title: String,
    val icon: ImageVector
) {
    object Scanner : Screen("scanner", "RedScan", Icons.Default.QrCodeScanner)
    object Settings : Screen("settings", "Settings", Icons.Default.Settings)
}
