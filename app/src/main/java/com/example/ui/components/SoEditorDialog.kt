package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.ElfStringEntry
import com.example.model.SoEditorState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxColors

private const val PAGE_BYTES = 512

@Composable
fun SoEditorDialog(
    state: SoEditorState,
    onSetPageOffset: (Int) -> Unit,
    onApplyHexPatch: (offsetHex: String, hexBytes: String) -> Unit,
    onApplyStringPatch: (offset: Int, maxSlotBytes: Int, newText: String) -> Unit,
    onUndo: () -> Unit,
    onSavePatch: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0=Hex, 1=ELF, 2=Strings
    var offsetInput by remember(state.pageOffset) {
        mutableStateOf("0x${state.pageOffset.toString(16).uppercase()}")
    }
    var hexInput by remember { mutableStateOf("") }
    var stringQuery by remember { mutableStateOf("") }
    var editingString by remember { mutableStateOf<ElfStringEntry?>(null) }

    val syntaxColors = LocalSyntaxColors.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 4.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                IconButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.testTag("so_editor_close")
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = "Close .so editor")
                                }
                                Column {
                                    Text(
                                        text = state.entryPath.substringAfterLast('/'),
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${state.elfInfo.elfClass} • ${state.elfInfo.machineAbi} • ${state.currentBytes.size / 1024} KB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconButton(
                                    onClick = onUndo,
                                    enabled = state.undoStack.isNotEmpty(),
                                    modifier = Modifier.testTag("so_undo_button")
                                ) {
                                    Icon(AppIcons.Undo, contentDescription = "Undo .so patch")
                                }
                                Button(
                                    onClick = onSavePatch,
                                    enabled = state.isDirty,
                                    modifier = Modifier
                                        .height(40.dp)
                                        .testTag("so_save_patch_button")
                                ) {
                                    Icon(AppIcons.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (state.isDirty) "Stage .SO" else "Clean")
                                }
                            }
                        }

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            listOf("Hex Editor", "ELF Sections", "Strings (${state.elfInfo.strings.size})").forEachIndexed { idx, label ->
                                SegmentedButton(
                                    selected = selectedTab == idx,
                                    onClick = { selectedTab = idx },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = 3),
                                    modifier = Modifier.testTag("so_tab_$idx")
                                ) {
                                    Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                // Body
                when (selectedTab) {
                    0 -> {
                        // Hex Editor Tab
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            // Page & Jump bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onSetPageOffset((state.pageOffset - PAGE_BYTES).coerceAtLeast(0)) },
                                    enabled = state.pageOffset > 0
                                ) {
                                    Text("Prev")
                                }
                                Text(
                                    text = "0x${state.pageOffset.toString(16).uppercase()} – 0x${minOf(state.currentBytes.size, state.pageOffset + PAGE_BYTES).toString(16).uppercase()}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = { onSetPageOffset(state.pageOffset + PAGE_BYTES) },
                                    enabled = state.pageOffset + PAGE_BYTES < state.currentBytes.size
                                ) {
                                    Text("Next")
                                }
                            }

                            // Hex Table (16 bytes per row)
                            val pageEnd = minOf(state.currentBytes.size, state.pageOffset + PAGE_BYTES)
                            val rowStarts = remember(state.pageOffset, pageEnd) {
                                (state.pageOffset until pageEnd step 16).toList()
                            }

                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .background(syntaxColors.editorBackground)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                items(rowStarts, key = { it }) { rowOff ->
                                    val rowEnd = minOf(rowOff + 16, pageEnd)
                                    val rowModified = (rowOff until rowEnd).any { it in state.modifiedOffsets }
                                    val hexText = (rowOff until rowEnd).joinToString(" ") { idx ->
                                        "%02X".format(state.currentBytes[idx].toInt() and 0xFF)
                                    }
                                    val asciiText = (rowOff until rowEnd).map { idx ->
                                        val c = state.currentBytes[idx].toInt() and 0xFF
                                        if (c in 32..126) c.toChar() else '.'
                                    }.joinToString("")

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (rowModified) syntaxColors.activeLineHighlight else syntaxColors.editorBackground
                                            )
                                            .clickable {
                                                offsetInput = "0x${rowOff.toString(16).uppercase()}"
                                                hexInput = hexText
                                            }
                                            .padding(vertical = 4.dp, horizontal = 4.dp)
                                            .horizontalScroll(rememberScrollState()),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = rowOff.toString(16).padStart(6, '0').uppercase(),
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            color = syntaxColors.lineNumber
                                        )
                                        Text(
                                            text = hexText,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            color = if (rowModified) MaterialTheme.colorScheme.tertiary else syntaxColors.xmlTag
                                        )
                                        Text(
                                            text = "|$asciiText|",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            color = syntaxColors.xmlValue
                                        )
                                    }
                                }
                            }

                            // Hex Patch Controls Dock
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 4.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Tap any row above to load bytes, or enter offset & hex bytes to patch:",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = offsetInput,
                                            onValueChange = { offsetInput = it },
                                            label = { Text("Offset") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .width(116.dp)
                                                .testTag("so_offset_input")
                                        )
                                        OutlinedTextField(
                                            value = hexInput,
                                            onValueChange = { hexInput = it },
                                            label = { Text("Hex Bytes (e.g. 00 00 80 D2)") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("so_hex_bytes_input")
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val parsed = offsetInput.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                                                if (parsed != null) onSetPageOffset(parsed)
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Jump Offset")
                                        }
                                        Button(
                                            onClick = { onApplyHexPatch(offsetInput, hexInput) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("so_apply_hex_patch_button")
                                        ) {
                                            Text("Patch Bytes")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        // ELF Header & Sections Tab
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                val elf = state.elfInfo
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("ELF Header Summary", style = MaterialTheme.typography.titleMedium)
                                        ElfInfoRow("Format / Class", elf.elfClass)
                                        ElfInfoRow("Architecture (ABI)", elf.machineAbi)
                                        ElfInfoRow("Type", elf.elfType)
                                        ElfInfoRow("Endianness", elf.endianness)
                                        ElfInfoRow("Entry Point", elf.entryPointHex)
                                        ElfInfoRow("Sections / Program Headers", "${elf.sectionCount} / ${elf.programHeaderCount}")
                                    }
                                }
                            }

                            item {
                                Text(
                                    text = "ELF Sections (tap to inspect in Hex Editor)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            items(state.elfInfo.sections) { sec ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onSetPageOffset(sec.offset.toInt())
                                            offsetInput = "0x${sec.offset.toString(16).uppercase()}"
                                            selectedTab = 0
                                        }
                                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(sec.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                            Text(
                                                text = "${sec.typeLabel} • Offset 0x${sec.offset.toString(16).uppercase()}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = "${sec.size} B",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        // Strings Tab
                        val filteredStrings = remember(state.elfInfo.strings, stringQuery) {
                            state.elfInfo.strings.filter {
                                stringQuery.isBlank() || it.value.contains(stringQuery, ignoreCase = true)
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = stringQuery,
                                onValueChange = { stringQuery = it },
                                placeholder = { Text("Search native .rodata / .dynstr strings...") },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(filteredStrings, key = { "${it.offset}_${it.value}" }) { entry ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { editingString = entry }
                                            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = "0x${entry.offset.toString(16).uppercase()}",
                                                    fontFamily = JetBrainsMonoFamily,
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                                )
                                            }
                                            Text(
                                                text = entry.value,
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 12.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(
                                                Icons.Filled.Edit,
                                                contentDescription = "Edit native string",
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val targetStr = editingString
    if (targetStr != null) {
        var draftText by remember(targetStr) { mutableStateOf(targetStr.value) }
        val byteLen = draftText.toByteArray(Charsets.UTF_8).size
        val fits = byteLen <= targetStr.maxSlotBytes

        AlertDialog(
            onDismissRequest = { editingString = null },
            title = { Text("Patch Native String In-Place") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Offset: 0x${targetStr.offset.toString(16).uppercase()} • Max slot: ${targetStr.maxSlotBytes} bytes",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        label = { Text("Replacement String ($byteLen/${targetStr.maxSlotBytes} B)") },
                        isError = !fits,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!fits) {
                        Text(
                            text = "Too long! Shorten text to <= ${targetStr.maxSlotBytes} bytes to preserve ELF alignment.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onApplyStringPatch(targetStr.offset, targetStr.maxSlotBytes, draftText)
                        editingString = null
                    },
                    enabled = fits
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            onSetPageOffset(targetStr.offset)
                            offsetInput = "0x${targetStr.offset.toString(16).uppercase()}"
                            editingString = null
                            selectedTab = 0
                        }
                    ) {
                        Text("View Hex")
                    }
                    TextButton(onClick = { editingString = null }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Composable
private fun ElfInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}
