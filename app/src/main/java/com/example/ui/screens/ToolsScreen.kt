package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import com.example.model.AabInspectionInfo
import com.example.model.ApkProjectWorkspace
import com.example.model.KeystoreProfile
import com.example.model.PipelineState
import com.example.ui.components.AppIcons
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun ToolsScreen(
    workspace: ApkProjectWorkspace?,
    keystores: List<KeystoreProfile>,
    selectedKeystoreId: String,
    pipelineState: PipelineState,
    selectedAabInfo: AabInspectionInfo?,
    isLoadingAab: Boolean,
    onSelectKeystore: (String) -> Unit,
    onCreateKeystore: (alias: String, cn: String, org: String, country: String, years: Int, pass: String) -> Unit,
    onSignApk: () -> Unit,
    onConvertToAab: (signBundle: Boolean) -> Unit,
    onPickAabFile: () -> Unit,
    onConvertAabToApk: (abiFilter: String?, signApk: Boolean) -> Unit,
    onOpenApkInWorkbench: (outputPath: String, fileName: String) -> Unit,
    onExportFile: (outputPath: String, suggestedName: String) -> Unit,
    onShareFile: (outputPath: String) -> Unit,
    onResetPipeline: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Signer, 1 = APK->AAB, 2 = AAB->APK
    var showCreateKeystoreDialog by remember { mutableStateOf(false) }
    var signBundle by remember { mutableStateOf(true) }
    var signConvertedApk by remember { mutableStateOf(true) }
    var selectedAbiFilter by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
            ) {
                SegmentedButton(
                    selected = selectedTab == 0,
                    onClick = {
                        selectedTab = 0
                        onResetPipeline()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                    modifier = Modifier.testTag("tab_apk_signer")
                ) {
                    Text("Sign APK", maxLines = 1)
                }
                SegmentedButton(
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        onResetPipeline()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                    modifier = Modifier.testTag("tab_aab_converter")
                ) {
                    Text("APK → AAB", maxLines = 1)
                }
                SegmentedButton(
                    selected = selectedTab == 2,
                    onClick = {
                        selectedTab = 2
                        onResetPipeline()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                    modifier = Modifier.testTag("tab_aab_to_apk")
                ) {
                    Text("AAB → APK", maxLines = 1)
                }
            }
        }

        when (selectedTab) {
            0 -> {
                if (workspace == null) {
                    item {
                        EmptyWorkbenchState(
                            title = "APK Signer",
                            subtitle = "Load an APK first to inspect signatures and re-sign with RSA-2048."
                        )
                    }
                } else {
                    item {
                        SignatureAuditCard(workspace = workspace)
                    }

                    item {
                        KeystoreSelectorCard(
                            keystores = keystores,
                            selectedId = selectedKeystoreId,
                            onSelect = onSelectKeystore,
                            onOpenCreateDialog = { showCreateKeystoreDialog = true }
                        )
                    }

                    item {
                        Button(
                            onClick = onSignApk,
                            enabled = pipelineState !is PipelineState.Running,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 720.dp)
                                .height(50.dp)
                                .testTag("rebuild_and_sign_button")
                        ) {
                            Icon(AppIcons.VerifiedUser, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Rebuild & Re-Sign APK (${workspace.modifiedCount} patches)")
                        }
                    }
                }
            }

            1 -> {
                if (workspace == null) {
                    item {
                        EmptyWorkbenchState(
                            title = "APK to AAB Converter",
                            subtitle = "Load an APK first to package it into an Android App Bundle (.aab)."
                        )
                    }
                } else {
                    item {
                        AabMappingPreviewCard(
                            workspace = workspace,
                            signBundle = signBundle,
                            onToggleSignBundle = { signBundle = it }
                        )
                    }

                    item {
                        Button(
                            onClick = { onConvertToAab(signBundle) },
                            enabled = pipelineState !is PipelineState.Running,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 720.dp)
                                .height(50.dp)
                                .testTag("convert_apk_to_aab_button")
                        ) {
                            Icon(AppIcons.Transform, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Convert APK to .AAB Bundle")
                        }
                    }
                }
            }

            else -> {
                item {
                    AabToApkSourceCard(
                        aabInfo = selectedAabInfo,
                        isLoading = isLoadingAab,
                        selectedAbiFilter = selectedAbiFilter,
                        signApk = signConvertedApk,
                        onPickAabFile = onPickAabFile,
                        onSelectAbiFilter = { selectedAbiFilter = it },
                        onToggleSignApk = { signConvertedApk = it }
                    )
                }

                if (selectedAabInfo != null && signConvertedApk) {
                    item {
                        KeystoreSelectorCard(
                            keystores = keystores,
                            selectedId = selectedKeystoreId,
                            onSelect = onSelectKeystore,
                            onOpenCreateDialog = { showCreateKeystoreDialog = true }
                        )
                    }
                }

                if (selectedAabInfo != null) {
                    item {
                        Button(
                            onClick = { onConvertAabToApk(selectedAbiFilter, signConvertedApk) },
                            enabled = pipelineState !is PipelineState.Running,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 720.dp)
                                .height(50.dp)
                                .testTag("convert_aab_to_apk_button")
                        ) {
                            Icon(AppIcons.Transform, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Convert .AAB to .APK")
                        }
                    }
                }
            }
        }

        if (pipelineState !is PipelineState.Idle) {
            item {
                PipelineStatusCard(
                    state = pipelineState,
                    onExportFile = onExportFile,
                    onShareFile = onShareFile,
                    onOpenApkInWorkbench = onOpenApkInWorkbench
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showCreateKeystoreDialog) {
        CreateKeystoreDialog(
            onDismiss = { showCreateKeystoreDialog = false },
            onCreate = { alias, cn, org, country, years, pass ->
                showCreateKeystoreDialog = false
                onCreateKeystore(alias, cn, org, country, years, pass)
            }
        )
    }
}

@Composable
private fun SignatureAuditCard(workspace: ApkProjectWorkspace) {
    val sig = workspace.signatureInfo
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = if (sig.isSigned) AppIcons.VerifiedUser else AppIcons.Shield,
                    contentDescription = null,
                    tint = if (sig.isSigned) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
                )
                Column {
                    Text("Source APK Signature Audit", style = MaterialTheme.typography.titleMedium)
                    Text(sig.schemeSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            AuditLine("Subject", sig.subjectDn)
            AuditLine("Algorithm", sig.algorithm)
            AuditLine("SHA-256", sig.sha256Fingerprint)
            AuditLine("Validity", "${sig.validFrom} -> ${sig.validUntil}")
        }
    }
}

@Composable
private fun AuditLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, fontFamily = JetBrainsMonoFamily)
    }
}

@Composable
private fun KeystoreSelectorCard(
    keystores: List<KeystoreProfile>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onOpenCreateDialog: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(AppIcons.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Signing Keystore (.p12)", style = MaterialTheme.typography.titleMedium)
                }
                OutlinedButton(
                    onClick = onOpenCreateDialog,
                    modifier = Modifier.testTag("new_keystore_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Key")
                }
            }

            keystores.forEach { ks ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(ks.id) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = ks.id == selectedId, onClick = { onSelect(ks.id) })
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (ks.isBuiltInDebug) "${ks.alias} (Built-in Debug)" else ks.alias,
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = "CN=${ks.commonName}, O=${ks.organization} • RSA-2048 (${ks.validityYears}y)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AabMappingPreviewCard(
    workspace: ApkProjectWorkspace,
    signBundle: Boolean,
    onToggleSignBundle: (Boolean) -> Unit
) {
    val dexCount = workspace.dexFiles.size
    val resCount = workspace.entries.count { it.path.startsWith("res/") }
    val nativeCount = workspace.entries.count { it.path.startsWith("lib/") }
    val assetCount = workspace.entries.count { it.path.startsWith("assets/") }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("App Bundle Conversion Pipeline", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Packages ${workspace.name} into a Google Play App Bundle module tree with BundleConfig.pb.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MappingRow("BundleConfig.pb", "bundletool 1.16.0")
                    MappingRow("base/manifest/AndroidManifest.xml", "1 manifest")
                    MappingRow("base/dex/classes*.dex", "$dexCount DEX files")
                    MappingRow("base/res/ & resources.pb", "$resCount resources")
                    MappingRow("base/lib/ & native.pb", "$nativeCount native binaries")
                    MappingRow("base/assets/ & assets.pb", "$assetCount assets")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sign Generated .AAB", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Include SHA-256 PKCS#7 signature block",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = signBundle, onCheckedChange = onToggleSignBundle)
            }
        }
    }
}

@Composable
private fun MappingRow(path: String, summary: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(path, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
        Text(summary, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AabToApkSourceCard(
    aabInfo: AabInspectionInfo?,
    isLoading: Boolean,
    selectedAbiFilter: String?,
    signApk: Boolean,
    onPickAabFile: () -> Unit,
    onSelectAbiFilter: (String?) -> Unit,
    onToggleSignApk: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("AAB to Universal APK Converter", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Select any Android App Bundle (.aab) file to extract its base & feature modules, repackage into an installable .apk, and sign with RSA-2048.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onPickAabFile,
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pick_aab_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Inspecting .AAB...")
                } else {
                    Icon(AppIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (aabInfo == null) "Select .AAB File" else "Change .AAB (${aabInfo.fileName})")
                }
            }

            if (aabInfo != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MappingRow("Bundle File", "${aabInfo.fileName} (${aabInfo.fileSizeBytes / 1024} KB)")
                        MappingRow("Modules", aabInfo.modules.joinToString().ifEmpty { "base" })
                        MappingRow("DEX / Resources", "${aabInfo.dexCount} DEX • ${aabInfo.resCount} res")
                        MappingRow("Assets / Manifest", "${aabInfo.assetCount} assets • ${if (aabInfo.hasManifest) "Manifest OK" else "No Manifest"}")
                        MappingRow("BundleConfig.pb", if (aabInfo.hasBundleConfig) "Present" else "Not found")
                    }
                }

                if (aabInfo.nativeAbis.isNotEmpty()) {
                    Text(
                        text = "Native ABI Filter",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = selectedAbiFilter == null,
                            onClick = { onSelectAbiFilter(null) },
                            label = { Text("Universal (All ABIs)") }
                        )
                        aabInfo.nativeAbis.forEach { abi ->
                            FilterChip(
                                selected = selectedAbiFilter == abi,
                                onClick = { onSelectAbiFilter(abi) },
                                label = { Text(abi) }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sign Output .APK", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Generate SHA-256 MANIFEST.MF, CERT.SF & CERT.RSA",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = signApk, onCheckedChange = onToggleSignApk)
                }
            }
        }
    }
}

@Composable
private fun PipelineStatusCard(
    state: PipelineState,
    onExportFile: (String, String) -> Unit,
    onShareFile: (String) -> Unit,
    onOpenApkInWorkbench: (String, String) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (state) {
                is PipelineState.Running -> {
                    Text(state.stageTitle, style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    LogBox(state.logs)
                }

                is PipelineState.Success -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Column {
                            Text(state.title, style = MaterialTheme.typography.titleMedium)
                            Text(state.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    LogBox(state.logs)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onExportFile(state.outputPath, state.fileName) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("export_output_button")
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save File")
                        }
                        OutlinedButton(
                            onClick = { onShareFile(state.outputPath) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("share_output_button")
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share")
                        }
                    }
                    if (state.fileName.endsWith(".apk", ignoreCase = true)) {
                        OutlinedButton(
                            onClick = { onOpenApkInWorkbench(state.outputPath, state.fileName) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .testTag("open_output_apk_button")
                        ) {
                            Icon(AppIcons.Android, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Inspect & Edit Output .APK")
                        }
                    }
                }

                is PipelineState.Error -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(AppIcons.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Text(state.message, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (state.logs.isNotEmpty()) LogBox(state.logs)
                }

                PipelineState.Idle -> Unit
            }
        }
    }
}

@Composable
private fun LogBox(logs: List<String>) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            logs.takeLast(8).forEach { line ->
                Text(
                    text = "> $line",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CreateKeystoreDialog(
    onDismiss: () -> Unit,
    onCreate: (alias: String, cn: String, org: String, country: String, years: Int, pass: String) -> Unit
) {
    var alias by remember { mutableStateOf("raizan_release") }
    var cn by remember { mutableStateOf("Raizan Modder") }
    var org by remember { mutableStateOf("Raizan Studio") }
    var country by remember { mutableStateOf("US") }
    var years by remember { mutableStateOf("25") }
    var pass by remember { mutableStateOf("raizan123") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Generate RSA-2048 Keystore") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("Key Alias") }, singleLine = true)
                OutlinedTextField(value = cn, onValueChange = { cn = it }, label = { Text("Common Name (CN)") }, singleLine = true)
                OutlinedTextField(value = org, onValueChange = { org = it }, label = { Text("Organization (O)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = country, onValueChange = { country = it.take(2) }, label = { Text("Country") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = years, onValueChange = { years = it.filter { c -> c.isDigit() } }, label = { Text("Years") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Keystore Password") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCreate(alias, cn, org, country, years.toIntOrNull() ?: 25, pass.ifBlank { "raizan123" })
                }
            ) {
                Text("Generate")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
