package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ApkArchiveEntry
import com.example.model.ApkEntryCategory
import com.example.model.ApkProjectWorkspace
import com.example.ui.components.AppIcons
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun ExplorerScreen(
    workspace: ApkProjectWorkspace?,
    hexPreview: Pair<String, String>?,
    onOpenXml: (String) -> Unit,
    onOpenDex: () -> Unit,
    onOpenSoEditor: (String) -> Unit,
    onOpenHexPreview: (String) -> Unit,
    onDismissHexPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(ApkEntryCategory.ALL) }

    if (workspace == null) {
        EmptyWorkbenchState(
            title = "No APK Loaded",
            subtitle = "Open an .apk file or inspect the live APK from Projects to browse decompiled entries.",
            modifier = modifier
        )
        return
    }

    val filteredEntries = remember(workspace.entries, searchQuery, selectedCategory) {
        workspace.entries.filter { entry ->
            val matchesCat = selectedCategory == ApkEntryCategory.ALL || entry.category == selectedCategory
            val matchesQuery = searchQuery.isBlank() || entry.path.contains(searchQuery, ignoreCase = true)
            matchesCat && matchesQuery
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Filter archive paths (e.g. manifest, dex, xml, lib)") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search archive") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .testTag("explorer_search_input"),
            shape = MaterialTheme.shapes.medium
        )

        Spacer(modifier = Modifier.height(8.dp))

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(ApkEntryCategory.entries) { category ->
                FilterChip(
                    selected = selectedCategory == category,
                    onClick = { selectedCategory = category },
                    label = { Text(category.label) }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "${filteredEntries.size} of ${workspace.entries.size} entries • Tap XML to edit, DEX to debug, .SO for ELF/Hex editor",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .padding(bottom = 6.dp)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filteredEntries, key = { it.path }) { entry ->
                ArchiveEntryRow(
                    entry = entry,
                    onClick = {
                        when {
                            entry.isTextReadable -> onOpenXml(entry.path)
                            entry.isDex -> onOpenDex()
                            entry.isSo -> onOpenSoEditor(entry.path)
                            else -> onOpenHexPreview(entry.path)
                        }
                    }
                )
            }
        }
    }

    if (hexPreview != null) {
        AlertDialog(
            onDismissRequest = onDismissHexPreview,
            title = {
                Text(
                    text = hexPreview.first.substringAfterLast('/'),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                ) {
                    Text(
                        text = hexPreview.second.ifEmpty { "(Empty binary stream)" },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissHexPreview) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun ArchiveEntryRow(entry: ApkArchiveEntry, onClick: () -> Unit) {
    val icon = when (entry.category) {
        ApkEntryCategory.MANIFEST, ApkEntryCategory.XML -> AppIcons.Code
        ApkEntryCategory.DEX -> AppIcons.Memory
        ApkEntryCategory.NATIVE -> AppIcons.DeveloperBoard
        ApkEntryCategory.SIGNATURE -> AppIcons.VerifiedUser
        ApkEntryCategory.RESOURCES -> AppIcons.ImageIcon
        else -> AppIcons.Description
    }
    val tint = when (entry.category) {
        ApkEntryCategory.MANIFEST -> MaterialTheme.colorScheme.secondary
        ApkEntryCategory.DEX -> MaterialTheme.colorScheme.tertiary
        ApkEntryCategory.XML -> MaterialTheme.colorScheme.primary
        ApkEntryCategory.SIGNATURE -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = entry.category.label, tint = tint, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.path,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatSize(entry.uncompressedSize)} • CRC ${entry.crc32.toString(16).uppercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (entry.isSo && !entry.isModified) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "EDIT .SO",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            if (entry.isModified) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "MOD",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyWorkbenchState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = AppIcons.FolderZip,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.2f MB", bytes / (1024f * 1024f))
}
