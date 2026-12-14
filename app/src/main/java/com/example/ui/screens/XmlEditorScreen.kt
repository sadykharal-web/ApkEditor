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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ApkProjectWorkspace
import com.example.ui.components.SyntaxHighlighter
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxColors

@Composable
fun XmlEditorScreen(
    workspace: ApkProjectWorkspace?,
    selectedPath: String,
    xmlContent: String,
    xmlOriginal: String,
    validationError: String?,
    canUndo: Boolean,
    canRedo: Boolean,
    fontSizeSp: Int,
    showLineNumbers: Boolean,
    onSelectFile: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSavePatch: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (workspace == null) {
        EmptyWorkbenchState(
            title = "XML Editor Ready",
            subtitle = "Load an APK in Projects to decode and edit AndroidManifest.xml and resource XML files.",
            modifier = modifier
        )
        return
    }

    val syntaxColors = LocalSyntaxColors.current
    var showFileMenu by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var isEditMode by remember { mutableStateOf(true) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }

    val xmlFiles = remember(workspace.entries) {
        workspace.entries.filter { it.isTextReadable }.map { it.path }
    }
    val isDirty = xmlContent != xmlOriginal
    val lines = remember(xmlContent) { xmlContent.lines() }

    Column(modifier = modifier.fillMaxSize()) {
        // Editor Header Controls
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .clickable { showFileMenu = true }
                                .padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = selectedPath.substringAfterLast('/'),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showFileMenu,
                            onDismissRequest = { showFileMenu = false }
                        ) {
                            xmlFiles.take(30).forEach { path ->
                                DropdownMenuItem(
                                    text = { Text(path, style = MaterialTheme.typography.bodySmall) },
                                    onClick = {
                                        showFileMenu = false
                                        onSelectFile(path)
                                    }
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onUndo,
                            enabled = canUndo,
                            modifier = Modifier.testTag("xml_undo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            onClick = onRedo,
                            enabled = canRedo,
                            modifier = Modifier.testTag("xml_redo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                        }
                        IconButton(
                            onClick = { showFindBar = !showFindBar },
                            modifier = Modifier.testTag("xml_find_button")
                        ) {
                            Icon(Icons.Filled.FindReplace, contentDescription = "Find and Replace")
                        }
                        IconButton(
                            onClick = { isEditMode = !isEditMode },
                            modifier = Modifier.testTag("xml_toggle_mode_button")
                        ) {
                            Icon(
                                imageVector = if (isEditMode) Icons.Filled.Visibility else Icons.Filled.Edit,
                                contentDescription = if (isEditMode) "Highlight Preview" else "Edit Raw XML"
                            )
                        }
                    }
                }

                // Validation & Save Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (validationError == null) Icons.Filled.CheckCircle else Icons.Filled.Error,
                            contentDescription = "XML syntax status",
                            tint = if (validationError == null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = validationError ?: "Valid XML • ${lines.size} lines",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (validationError == null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = onSavePatch,
                        enabled = isDirty && validationError == null,
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("xml_save_patch_button")
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isDirty) "Stage Patch" else "Staged", style = MaterialTheme.typography.labelLarge)
                    }
                }

                AnimatedVisibility(visible = showFindBar) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            placeholder = { Text("Find", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            placeholder = { Text("Replace", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                if (findQuery.isNotEmpty()) {
                                    onContentChange(xmlContent.replace(findQuery, replaceQuery))
                                }
                            }
                        ) {
                            Text("All")
                        }
                    }
                }

                // Quick Snippet Chips
                LazyRow(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val snippets = listOf(
                        "exported=\"true\"" to " android:exported=\"true\"",
                        "debuggable=\"true\"" to " android:debuggable=\"true\"",
                        "<uses-permission>" to "\n    <uses-permission android:name=\"android.permission.INTERNET\" />",
                        "<meta-data>" to "\n        <meta-data android:name=\"raizan.mod\" android:value=\"enabled\" />"
                    )
                    items(snippets) { (label, snippet) ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                val insertIdx = xmlContent.lastIndexOf("</manifest>").let {
                                    if (it > 0) it else xmlContent.length
                                }
                                val updated = buildString {
                                    append(xmlContent.substring(0, insertIdx))
                                    append(snippet)
                                    append("\n")
                                    append(xmlContent.substring(insertIdx))
                                }
                                onContentChange(updated)
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        }

        // Code Canvas
        val vScroll = rememberScrollState()
        val hScroll = rememberScrollState()
        val lineHeight = (fontSizeSp + 6).sp

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(syntaxColors.editorBackground)
                .verticalScroll(vScroll)
        ) {
            if (showLineNumbers) {
                Column(
                    modifier = Modifier
                        .background(syntaxColors.gutterBackground)
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    lines.indices.forEach { idx ->
                        Text(
                            text = (idx + 1).toString(),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeight,
                            color = syntaxColors.lineNumber
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(hScroll)
                    .padding(10.dp)
            ) {
                if (isEditMode) {
                    BasicTextField(
                        value = xmlContent,
                        onValueChange = onContentChange,
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeight,
                            color = MaterialTheme.colorScheme.onBackground
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("xml_code_input")
                    )
                } else {
                    Column {
                        lines.forEach { line ->
                            Text(
                                text = SyntaxHighlighter.highlightXmlLine(line, syntaxColors),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = fontSizeSp.sp,
                                lineHeight = lineHeight
                            )
                        }
                    }
                }
            }
        }
    }
}
