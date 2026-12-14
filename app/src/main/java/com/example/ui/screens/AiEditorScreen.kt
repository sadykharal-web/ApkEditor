package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AiApkFlaw
import com.example.model.AiEditTargetType
import com.example.model.AiEditUiState
import com.example.model.AiImprovementSuggestion
import com.example.model.AiInspectUiState
import com.example.model.AiPatchChange
import com.example.model.ApkProjectWorkspace
import com.example.model.FlawSeverity
import com.example.model.SuggestionImpact
import com.example.ui.components.AppIcons
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiEditorScreen(
    workspace: ApkProjectWorkspace?,
    inspectState: AiInspectUiState,
    editState: AiEditUiState,
    onInspectApk: (focusArea: String) -> Unit,
    onApplyEditRequest: (request: String) -> Unit,
    onRevertPatch: (AiPatchChange) -> Unit,
    onOpenXmlTarget: (String) -> Unit,
    onOpenSmaliTarget: () -> Unit,
    onNavigateTools: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (workspace == null) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Load an APK from Projects to run AI Inspection & Editing.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    var focusArea by rememberSaveable { mutableStateOf("Full Audit") }
    var requestPrompt by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val focusOptions = remember {
        listOf("Full Audit", "Security & Privacy", "Play Policy", "Performance & Size")
    }
    val quickRequests = remember {
        listOf(
            "Harden AndroidManifest.xml (debuggable false & secure flags)",
            "Set targetSdk to 35 and minSdk to 24",
            "Bump versionName and versionCode",
            "Audit and tighten exported components in Manifest"
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = AppIcons.AutoAwesome,
                                        contentDescription = "AI Inspector",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "AI Inspector & Auto-Editor",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "${workspace.name} • ${workspace.manifestSummary.packageName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (workspace.modifiedCount > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = CircleShape
                            ) {
                                Text(
                                    text = "${workspace.modifiedCount} patched",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        focusOptions.forEach { option ->
                            FilterChip(
                                selected = focusArea == option,
                                onClick = { focusArea = option },
                                label = { Text(option, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }

                    Button(
                        onClick = { onInspectApk(focusArea) },
                        enabled = inspectState !is AiInspectUiState.Loading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("ai_inspect_button")
                    ) {
                        if (inspectState is AiInspectUiState.Loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(inspectState.status, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else {
                            Icon(AppIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Inspect App & Find Flaws")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Request App Changes with AI",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Describe changes in English, Roman Urdu, or Urdu (e.g. targetSdk update, permissions, security hardening, Smali/XML patch).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = requestPrompt,
                        onValueChange = { requestPrompt = it },
                        label = { Text("What should AI change in this app?") },
                        placeholder = { Text("e.g. Set targetSdk 35 and disable debuggable flag...") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_request_input")
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        quickRequests.forEach { preset ->
                            AssistChip(
                                onClick = { requestPrompt = preset },
                                label = {
                                    Text(
                                        text = preset,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (requestPrompt.isNotBlank()) {
                                onApplyEditRequest(requestPrompt.trim())
                            }
                        },
                        enabled = requestPrompt.isNotBlank() && editState !is AiEditUiState.Loading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("ai_apply_request_button")
                    ) {
                        if (editState is AiEditUiState.Loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSecondary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(editState.status, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else {
                            Icon(AppIcons.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Apply Requested Changes")
                        }
                    }
                }
            }
        }

        if (inspectState is AiInspectUiState.Error) {
            item {
                ErrorBannerCard(
                    title = "AI Inspection Failed",
                    message = inspectState.message,
                    onRetry = { onInspectApk(focusArea) }
                )
            }
        }

        if (editState is AiEditUiState.Error) {
            item {
                ErrorBannerCard(
                    title = "AI Edit Failed",
                    message = editState.message,
                    onRetry = if (requestPrompt.isNotBlank()) {
                        { onApplyEditRequest(requestPrompt.trim()) }
                    } else null
                )
            }
        }

        if (editState is AiEditUiState.Loading) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(editState.status, style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (editState is AiEditUiState.Success) {
            item {
                AiEditResultCard(
                    result = editState.result,
                    onRevertPatch = onRevertPatch,
                    onOpenXmlTarget = onOpenXmlTarget,
                    onOpenSmaliTarget = onOpenSmaliTarget,
                    onNavigateTools = onNavigateTools
                )
            }
        }

        if (inspectState is AiInspectUiState.Success) {
            val report = inspectState.report
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Audit Report • ${report.appName}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "${report.flaws.size} flaws • ${report.suggestions.size} suggestions",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val scoreColor = when {
                                report.overallScore >= 80 -> MaterialTheme.colorScheme.secondary
                                report.overallScore >= 55 -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.error
                            }
                            Surface(
                                color = scoreColor.copy(alpha = 0.16f),
                                shape = CircleShape
                            ) {
                                Text(
                                    text = "${report.overallScore}/100",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = scoreColor,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }

                        Text(
                            text = report.summary,
                            style = MaterialTheme.typography.bodyMedium
                        )

                        TabRow(selectedTabIndex = selectedTab.coerceIn(0, 1)) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Flaws (${report.flaws.size})") }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Suggestions (${report.suggestions.size})") }
                            )
                        }
                    }
                }
            }

            if (selectedTab == 0) {
                if (report.flaws.isEmpty()) {
                    item {
                        Text(
                            text = "No critical flaws detected for this audit scope.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                } else {
                    items(report.flaws, key = { "${it.id}_${it.title}" }) { flaw ->
                        FlawItemCard(
                            flaw = flaw,
                            isApplying = editState is AiEditUiState.Loading,
                            onFixWithAi = {
                                requestPrompt = flaw.fixPrompt
                                onApplyEditRequest(flaw.fixPrompt)
                            }
                        )
                    }
                }
            } else {
                if (report.suggestions.isEmpty()) {
                    item {
                        Text(
                            text = "No extra suggestions generated.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    itemsIndexed(report.suggestions) { idx, suggestion ->
                        SuggestionItemCard(
                            index = idx,
                            suggestion = suggestion,
                            isApplying = editState is AiEditUiState.Loading,
                            onApply = {
                                requestPrompt = suggestion.actionPrompt
                                onApplyEditRequest(suggestion.actionPrompt)
                            }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun FlawItemCard(
    flaw: AiApkFlaw,
    isApplying: Boolean,
    onFixWithAi: () -> Unit
) {
    val sevColor = when (flaw.severity) {
        FlawSeverity.CRITICAL, FlawSeverity.HIGH -> MaterialTheme.colorScheme.error
        FlawSeverity.MEDIUM -> MaterialTheme.colorScheme.tertiary
        FlawSeverity.LOW -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = sevColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = flaw.severity.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = sevColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = flaw.category.name,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = flaw.id,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(text = flaw.title, style = MaterialTheme.typography.titleSmall)

            Text(
                text = flaw.location,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = JetBrainsMonoFamily,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = flaw.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (flaw.fixPrompt.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = onFixWithAi,
                        enabled = !isApplying,
                        modifier = Modifier.testTag("ai_fix_flaw_${flaw.id}")
                    ) {
                        Icon(AppIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Fix with AI")
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionItemCard(
    index: Int,
    suggestion: AiImprovementSuggestion,
    isApplying: Boolean,
    onApply: () -> Unit
) {
    val impactColor = when (suggestion.impact) {
        SuggestionImpact.HIGH -> MaterialTheme.colorScheme.secondary
        SuggestionImpact.MEDIUM -> MaterialTheme.colorScheme.primary
        SuggestionImpact.LOW -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = suggestion.title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = impactColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "${suggestion.impact.name} IMPACT",
                        style = MaterialTheme.typography.labelSmall,
                        color = impactColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = suggestion.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (suggestion.actionPrompt.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = onApply,
                        enabled = !isApplying,
                        modifier = Modifier.testTag("ai_apply_suggestion_$index")
                    ) {
                        Icon(AppIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Apply Suggestion")
                    }
                }
            }
        }
    }
}

@Composable
private fun AiEditResultCard(
    result: com.example.model.AiEditResult,
    onRevertPatch: (AiPatchChange) -> Unit,
    onOpenXmlTarget: (String) -> Unit,
    onOpenSmaliTarget: () -> Unit,
    onNavigateTools: () -> Unit
) {
    var expandedIdx by remember { mutableStateOf<Int?>(null) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.5.dp, MaterialTheme.colorScheme.secondary, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.CheckCircle,
                    contentDescription = "AI edit status",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (result.appliedChanges.any { it.applied }) {
                        "Requested Changes Applied & Staged"
                    } else {
                        "AI Change Analysis"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Text(
                text = result.explanation,
                style = MaterialTheme.typography.bodyMedium
            )

            result.appliedChanges.forEachIndexed { idx, change ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = change.targetPath,
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = JetBrainsMonoFamily,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                color = if (change.applied) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = if (change.applied) "STAGED" else "SKIPPED",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = change.summary,
                            style = MaterialTheme.typography.bodySmall
                        )

                        if (!change.errorNote.isNullOrBlank()) {
                            Text(
                                text = change.errorNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    expandedIdx = if (expandedIdx == idx) null else idx
                                }
                            ) {
                                Text(if (expandedIdx == idx) "Hide Preview" else "View Content")
                            }
                            if (change.applied) {
                                TextButton(
                                    onClick = {
                                        if (change.targetType == AiEditTargetType.XML) {
                                            onOpenXmlTarget(change.targetPath)
                                        } else {
                                            onOpenSmaliTarget()
                                        }
                                    }
                                ) {
                                    Text("Open Editor")
                                }
                                TextButton(onClick = { onRevertPatch(change) }) {
                                    Text("Revert", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }

                        AnimatedVisibility(visible = expandedIdx == idx) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                HorizontalDivider()
                                Text(
                                    text = change.afterContent.take(1600),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (result.postNotes.isNotBlank()) {
                Text(
                    text = result.postNotes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (result.appliedChanges.any { it.applied }) {
                Button(
                    onClick = onNavigateTools,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Icon(AppIcons.Transform, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Rebuild & Sign Patched APK")
                }
            }
        }
    }
}

@Composable
private fun ErrorBannerCard(
    title: String,
    message: String,
    onRetry: (() -> Unit)?
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.error, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(AppIcons.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text(text = title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            }
            Text(text = message, style = MaterialTheme.typography.bodySmall)
            if (onRetry != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onRetry) {
                        Text("Retry")
                    }
                }
            }
        }
    }
}
