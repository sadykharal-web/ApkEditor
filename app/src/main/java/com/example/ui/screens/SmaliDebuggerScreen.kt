package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ApkProjectWorkspace
import com.example.model.DebuggerState
import com.example.model.DexClassInfo
import com.example.ui.components.SyntaxHighlighter
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxColors

@Composable
fun SmaliDebuggerScreen(
    workspace: ApkProjectWorkspace?,
    selectedClass: DexClassInfo?,
    selectedMethodIndex: Int,
    smaliSource: String,
    isEditMode: Boolean,
    debuggerState: DebuggerState,
    fontSizeSp: Int,
    onSelectClass: (DexClassInfo) -> Unit,
    onSelectMethod: (Int) -> Unit,
    onUpdateSmali: (String) -> Unit,
    onToggleEditMode: () -> Unit,
    onSaveSmaliPatch: () -> Unit,
    onToggleBreakpoint: (Int) -> Unit,
    onStep: () -> Unit,
    onRunToBreakpoint: () -> Unit,
    onResetDebugger: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (workspace == null) {
        EmptyWorkbenchState(
            title = "Smali Debugger Ready",
            subtitle = "Load an APK to disassemble Dalvik .dex classes and step-debug Smali bytecode.",
            modifier = modifier
        )
        return
    }

    var showClassPicker by remember { mutableStateOf(false) }
    var classSearch by remember { mutableStateOf("") }
    var showTraceConsole by remember { mutableStateOf(false) }
    val syntaxColors = LocalSyntaxColors.current
    val lines = remember(smaliSource) { smaliSource.lines() }
    val lineHeight = (fontSizeSp + 6).sp

    Column(modifier = modifier.fillMaxSize()) {
        // Class & Method Selector + Debugger Toolbar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showClassPicker = true }
                            .testTag("smali_class_picker_button")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(
                                text = selectedClass?.simpleName ?: "Select DEX Class",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = selectedClass?.packageName?.ifEmpty { "(default pkg)" }
                                    ?: "${workspace.dexClasses.size} classes indexed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    IconButton(
                        onClick = onToggleEditMode,
                        modifier = Modifier.testTag("smali_edit_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isEditMode) Icons.Filled.BugReport else Icons.Filled.Edit,
                            contentDescription = if (isEditMode) "Switch to Debugger" else "Edit Smali"
                        )
                    }

                    if (isEditMode) {
                        Button(
                            onClick = onSaveSmaliPatch,
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("smali_save_button")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Patch", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                // Method Selector Chips
                if (selectedClass != null && selectedClass.methods.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(selectedClass.methods) { idx, method ->
                            FilterChip(
                                selected = idx == selectedMethodIndex,
                                onClick = { onSelectMethod(idx) },
                                label = {
                                    Text(
                                        text = "${method.name}()",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }

                // Step-Debugger Controls
                if (!isEditMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .clickable(onClick = onRunToBreakpoint)
                                    .testTag("smali_run_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Run", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Run", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .clickable(onClick = onStep)
                                    .testTag("smali_step_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.SkipNext, contentDescription = "Step", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Step", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }

                            IconButton(
                                onClick = onResetDebugger,
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("smali_reset_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Reset Debugger", modifier = Modifier.size(18.dp))
                            }
                        }

                        TextButton(onClick = { showTraceConsole = !showTraceConsole }) {
                            Text(
                                text = if (showTraceConsole) "Hide Trace" else "Trace (${debuggerState.traceLog.size})",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }

        // Main Smali Code / Debugger Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(syntaxColors.editorBackground)
        ) {
            if (isEditMode) {
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                BasicTextField(
                    value = smaliSource,
                    onValueChange = onUpdateSmali,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = fontSizeSp.sp,
                        lineHeight = lineHeight,
                        color = MaterialTheme.colorScheme.onBackground
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(vScroll)
                        .horizontalScroll(hScroll)
                        .padding(12.dp)
                        .testTag("smali_code_editor")
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(lines) { idx, line ->
                        val isCurrent = idx == debuggerState.currentLineIndex
                        val hasBp = idx in debuggerState.breakpoints
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isCurrent) syntaxColors.activeLineHighlight else syntaxColors.editorBackground
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Breakpoint Gutter (tap to toggle)
                            Row(
                                modifier = Modifier
                                    .background(syntaxColors.gutterBackground)
                                    .clickable { onToggleBreakpoint(idx) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(
                                            color = if (hasBp) syntaxColors.breakpointColor else androidx.compose.ui.graphics.Color.Transparent,
                                            shape = CircleShape
                                        )
                                )
                                Text(
                                    text = (idx + 1).toString().padStart(3, ' '),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = fontSizeSp.sp,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else syntaxColors.lineNumber
                                )
                            }

                            Text(
                                text = SyntaxHighlighter.highlightSmaliLine(line, syntaxColors),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = fontSizeSp.sp,
                                lineHeight = lineHeight,
                                modifier = Modifier
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                                    .horizontalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }
        }

        // Live Register & Watch Inspector Dock
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Registers (${debuggerState.registers.size})",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = debuggerState.statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (debuggerState.registers.isEmpty()) {
                    Text(
                        text = "Tap Step or Run to inspect v0..vN register state",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(debuggerState.registers.values.toList(), key = { it.name }) { reg ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${reg.name}:",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = reg.displayValue,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = showTraceConsole) {
                    Surface(
                        color = syntaxColors.editorBackground,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                    ) {
                        LazyColumn(modifier = Modifier.padding(8.dp)) {
                            items(debuggerState.traceLog) { log ->
                                Text(
                                    text = log,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClassPicker) {
        val filteredClasses = remember(workspace.dexClasses, classSearch) {
            workspace.dexClasses.filter {
                classSearch.isBlank() || it.readableName.contains(classSearch, ignoreCase = true)
            }.take(80)
        }
        AlertDialog(
            onDismissRequest = { showClassPicker = false },
            title = { Text("Select Dalvik Class (${workspace.dexClasses.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = classSearch,
                        onValueChange = { classSearch = it },
                        placeholder = { Text("Filter package or class...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(modifier = Modifier.height(300.dp)) {
                        items(filteredClasses, key = { "${it.dexFileName}:${it.descriptor}" }) { cls ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showClassPicker = false
                                        onSelectClass(cls)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text(cls.simpleName, style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = "${cls.packageName} • ${cls.dexFileName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showClassPicker = false }) { Text("Close") }
            }
        )
    }
}
