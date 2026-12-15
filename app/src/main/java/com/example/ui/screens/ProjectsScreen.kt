package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ApkProjectWorkspace
import com.example.ui.components.AppIcons
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    workspace: ApkProjectWorkspace?,
    recentWorkspaces: List<ApkProjectWorkspace>,
    isLoading: Boolean,
    onOpenApkClick: () -> Unit,
    onSelectInstalledClick: () -> Unit,
    onSelectWorkspace: (ApkProjectWorkspace) -> Unit,
    onNavigateExplorer: () -> Unit,
    onNavigateAiEditor: () -> Unit,
    onNavigateXml: () -> Unit,
    onNavigateSmali: () -> Unit,
    onNavigateTools: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            HeroWorkbenchCard(
                isLoading = isLoading,
                onOpenApkClick = onOpenApkClick,
                onSelectInstalledClick = onSelectInstalledClick
            )
        }

        if (workspace != null) {
            item {
                ActiveWorkspaceSummaryCard(
                    workspace = workspace,
                    onNavigateExplorer = onNavigateExplorer,
                    onNavigateXml = onNavigateXml,
                    onNavigateSmali = onNavigateSmali,
                    onNavigateTools = onNavigateTools
                )
            }

            item {
                QuickActionsGrid(
                    onNavigateExplorer = onNavigateExplorer,
                    onNavigateAiEditor = onNavigateAiEditor,
                    onNavigateXml = onNavigateXml,
                    onNavigateSmali = onNavigateSmali,
                    onNavigateTools = onNavigateTools
                )
            }

            item {
                ManifestSnapshotCard(workspace = workspace)
            }
        }

        if (recentWorkspaces.size > 1) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Recent Workspaces",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(recentWorkspaces, key = { it.id }) { item ->
                            val isSelected = item.id == workspace?.id
                            Card(
                                modifier = Modifier
                                    .width(210.dp)
                                    .clickable { onSelectWorkspace(item) }
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        shape = MaterialTheme.shapes.medium
                                    ),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface
                                )
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.manifestSummary.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "${item.entries.size} entries • ${item.dexClasses.size} classes",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun HeroWorkbenchCard(
    isLoading: Boolean,
    onOpenApkClick: () -> Unit,
    onSelectInstalledClick: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_workbench_banner_1797252491783),
                contentDescription = "Raizan APK Workbench visual header",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x660B1017),
                                Color(0xEE0B1017)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = Color(0x3322D3EE),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "DEX • AXML • SMALI • AAB",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF67E8F9),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Raizan APK Workbench",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Text(
                    text = "Decompile archives, patch binary XML & Smali, re-sign v1+v2 RSA-2048, and package App Bundles.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onOpenApkClick,
                        enabled = !isLoading,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("open_apk_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(AppIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open .APK", maxLines = 1)
                        }
                    }

                    OutlinedButton(
                        onClick = onSelectInstalledClick,
                        enabled = !isLoading,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("select_installed_apk_button"),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Icon(AppIcons.Android, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Installed Apps", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveWorkspaceSummaryCard(
    workspace: ApkProjectWorkspace,
    onNavigateExplorer: () -> Unit,
    onNavigateXml: () -> Unit,
    onNavigateSmali: () -> Unit,
    onNavigateTools: () -> Unit
) {
    val manifest = workspace.manifestSummary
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workspace.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = manifest.packageName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Surface(
                    color = if (workspace.signatureInfo.isSigned) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    },
                    shape = CircleShape
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (workspace.signatureInfo.isSigned) AppIcons.VerifiedUser else AppIcons.Shield,
                            contentDescription = "Signature status",
                            modifier = Modifier.size(14.dp),
                            tint = if (workspace.signatureInfo.isSigned) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                        )
                        Text(
                            text = if (workspace.signatureInfo.isSigned) "Signed" else "Unsigned",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatPill("Version", "${manifest.versionName} (${manifest.versionCode})", Modifier.weight(1f))
                StatPill("SDK", "min ${manifest.minSdk} / tgt ${manifest.targetSdk}", Modifier.weight(1f))
                StatPill("Size", "${(workspace.fileSizeBytes / 1024)} KB", Modifier.weight(1f))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatPill("Entries", "${workspace.entries.size}", Modifier.weight(1f))
                StatPill("DEX Classes", "${workspace.dexClasses.size}", Modifier.weight(1f))
                StatPill("Patched", "${workspace.modifiedCount}", Modifier.weight(1f))
            }

            AnimatedVisibility(visible = workspace.isSplitBaseOnly) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Split APK detected (base.apk only). Standalone installs of Play Store split apps fail unless a full/universal APK is used.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            AnimatedVisibility(visible = workspace.modifiedCount > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigateTools() }
                ) {
                    Text(
                        text = "${workspace.modifiedCount} staged modification(s) ready — tap to Rebuild & Re-Sign APK",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = JetBrainsMonoFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuickActionsGrid(
    onNavigateExplorer: () -> Unit,
    onNavigateAiEditor: () -> Unit,
    onNavigateXml: () -> Unit,
    onNavigateSmali: () -> Unit,
    onNavigateTools: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Workbench Modules",
            style = MaterialTheme.typography.titleMedium
        )
        ToolTile(
            title = "AI Inspector & Auto-Editor",
            subtitle = "Find flaws, review suggestions & auto-patch XML/Smali",
            icon = AppIcons.AutoAwesome,
            accent = MaterialTheme.colorScheme.primary,
            onClick = onNavigateAiEditor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tile_ai_editor")
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolTile(
                title = "Decompile",
                subtitle = "Archive & HEX",
                icon = AppIcons.Memory,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onNavigateExplorer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tile_explorer")
            )
            ToolTile(
                title = "XML Editor",
                subtitle = "AXML & Manifest",
                icon = AppIcons.Code,
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onNavigateXml,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tile_xml_editor")
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolTile(
                title = "Smali Debug",
                subtitle = "Step & Registers",
                icon = AppIcons.BugReport,
                accent = MaterialTheme.colorScheme.tertiary,
                onClick = onNavigateSmali,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tile_smali_debugger")
            )
            ToolTile(
                title = "Sign & AAB",
                subtitle = "RSA-2048 & Bundle",
                icon = AppIcons.Transform,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onNavigateTools,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tile_tools")
            )
        }
    }
}

@Composable
private fun ToolTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(22.dp))
                }
            }
            Column {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManifestSnapshotCard(workspace: ApkProjectWorkspace) {
    val manifest = workspace.manifestSummary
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AppIcons.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(
                    text = "Decoded Manifest Components",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (manifest.activities.isNotEmpty()) {
                Text(
                    text = "Activities (${manifest.activities.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    manifest.activities.take(6).forEach { act ->
                        AssistChip(
                            onClick = {},
                            label = { Text(act.substringAfterLast('.'), style = MaterialTheme.typography.labelSmall) },
                            leadingIcon = { Icon(AppIcons.Description, contentDescription = null, modifier = Modifier.size(14.dp)) }
                        )
                    }
                }
            }

            if (manifest.permissions.isNotEmpty()) {
                Text(
                    text = "Permissions (${manifest.permissions.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    manifest.permissions.take(8).forEach { perm ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = perm.substringAfterLast('.'),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "Zero dangerous permissions requested (Play-Compliant).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}
