package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.EditorSettings
import com.example.model.ThemeMode
import kotlin.math.roundToInt

@Composable
fun SettingsDialog(
    settings: EditorSettings,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetFontSize: (Int) -> Unit,
    onSetShowLineNumbers: (Boolean) -> Unit,
    onSetAutoSign: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Workbench Preferences") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Appearance Theme", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onSetThemeMode(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("theme_mode_${mode.name.lowercase()}")
                            )
                        }
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Editor Font Size", style = MaterialTheme.typography.titleSmall)
                        Text("${settings.editorFontSizeSp} sp", style = MaterialTheme.typography.labelMedium)
                    }
                    Slider(
                        value = settings.editorFontSizeSp.toFloat(),
                        onValueChange = { onSetFontSize(it.roundToInt()) },
                        valueRange = 11f..20f,
                        steps = 8
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Show Line Numbers", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.showLineNumbers,
                        onCheckedChange = onSetShowLineNumbers
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-Sign Rebuilt APKs", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.autoSignOnRebuild,
                        onCheckedChange = onSetAutoSign
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}
