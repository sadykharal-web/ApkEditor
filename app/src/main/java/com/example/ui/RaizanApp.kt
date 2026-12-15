package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.ThemeMode
import com.example.ui.components.AppIcons
import com.example.ui.components.InstalledAppsDialog
import com.example.ui.components.SettingsDialog
import com.example.ui.components.SoEditorDialog
import com.example.ui.screens.AiEditorScreen
import com.example.ui.screens.ExplorerScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SmaliDebuggerScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.screens.XmlEditorScreen
import com.example.viewmodel.RaizanViewModel

object RaizanRoutes {
    const val PROJECTS = "projects"
    const val EXPLORER = "explorer"
    const val AI_EDITOR = "ai_editor"
    const val XML_EDITOR = "xml_editor"
    const val SMALI_DEBUGGER = "smali_debugger"
    const val TOOLS = "tools"
}

private data class NavItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaizanApp(
    viewModel: RaizanViewModel,
    isDarkActive: Boolean
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: RaizanRoutes.PROJECTS

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val workspace by viewModel.workspace.collectAsStateWithLifecycle()
    val recentWorkspaces by viewModel.recentWorkspaces.collectAsStateWithLifecycle()
    val isLoadingApk by viewModel.isLoadingApk.collectAsStateWithLifecycle()
    val selectedXmlPath by viewModel.selectedXmlPath.collectAsStateWithLifecycle()
    val xmlContent by viewModel.xmlContent.collectAsStateWithLifecycle()
    val xmlOriginal by viewModel.xmlOriginalContent.collectAsStateWithLifecycle()
    val xmlValidationError by viewModel.xmlValidationError.collectAsStateWithLifecycle()
    val canUndoXml by viewModel.canUndoXml.collectAsStateWithLifecycle()
    val canRedoXml by viewModel.canRedoXml.collectAsStateWithLifecycle()
    val hexPreview by viewModel.hexPreview.collectAsStateWithLifecycle()
    val soEditorState by viewModel.soEditorState.collectAsStateWithLifecycle()
    val selectedDexClass by viewModel.selectedDexClass.collectAsStateWithLifecycle()
    val selectedMethodIndex by viewModel.selectedMethodIndex.collectAsStateWithLifecycle()
    val smaliSource by viewModel.smaliSource.collectAsStateWithLifecycle()
    val isSmaliEditMode by viewModel.isSmaliEditMode.collectAsStateWithLifecycle()
    val debuggerState by viewModel.debuggerState.collectAsStateWithLifecycle()
    val keystores by viewModel.keystores.collectAsStateWithLifecycle()
    val selectedKeystoreId by viewModel.selectedKeystoreId.collectAsStateWithLifecycle()
    val pipelineState by viewModel.pipelineState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val isLoadingInstalledApps by viewModel.isLoadingInstalledApps.collectAsStateWithLifecycle()
    val showInstalledAppsDialog by viewModel.showInstalledAppsDialog.collectAsStateWithLifecycle()
    val aiInspectState by viewModel.aiInspectState.collectAsStateWithLifecycle()
    val aiEditState by viewModel.aiEditState.collectAsStateWithLifecycle()
    val selectedAabInfo by viewModel.selectedAabInfo.collectAsStateWithLifecycle()
    val isLoadingAab by viewModel.isLoadingAab.collectAsStateWithLifecycle()

    var showSettings by remember { mutableStateOf(false) }
    var pendingExportPath by remember { mutableStateOf<String?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val openApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importApk(uri)
        }
    }

    val openAabLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAabForConversion(uri)
        }
    }

    val createExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val src = pendingExportPath
        if (uri != null && src != null) {
            viewModel.exportOutputToSaf(src, uri)
        }
        pendingExportPath = null
    }

    val navItems = remember {
        listOf(
            NavItem(RaizanRoutes.PROJECTS, "Home", Icons.Filled.Home, Icons.Outlined.Home),
            NavItem(RaizanRoutes.AI_EDITOR, "AI", AppIcons.AutoAwesome, AppIcons.AutoAwesome),
            NavItem(RaizanRoutes.EXPLORER, "Explore", AppIcons.Memory, AppIcons.Memory),
            NavItem(RaizanRoutes.XML_EDITOR, "XML", AppIcons.Code, AppIcons.Code),
            NavItem(RaizanRoutes.SMALI_DEBUGGER, "Smali", AppIcons.BugReport, AppIcons.BugReport),
            NavItem(RaizanRoutes.TOOLS, "Build", AppIcons.Transform, AppIcons.Transform)
        )
    }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "Raizan Apk Editor",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (workspace != null) {
                                Text(
                                    text = workspace?.manifestSummary?.packageName.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.openInstalledAppsPicker() },
                            modifier = Modifier.testTag("topbar_installed_apps")
                        ) {
                            Icon(AppIcons.Android, contentDescription = "Select installed app APK")
                        }
                        IconButton(
                            onClick = {
                                openApkLauncher.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/octet-stream",
                                        "*/*"
                                    )
                                )
                            },
                            modifier = Modifier.testTag("topbar_open_apk")
                        ) {
                            Icon(AppIcons.FolderOpen, contentDescription = "Open APK file")
                        }
                        IconButton(
                            onClick = {
                                val next = if (isDarkActive) ThemeMode.LIGHT else ThemeMode.DARK
                                viewModel.setThemeMode(next)
                            },
                            modifier = Modifier.testTag("topbar_theme_toggle")
                        ) {
                            Icon(
                                imageVector = if (isDarkActive) AppIcons.LightMode else AppIcons.DarkMode,
                                contentDescription = "Toggle Dark or Light Mode"
                            )
                        }
                        IconButton(
                            onClick = { showSettings = true },
                            modifier = Modifier.testTag("topbar_settings")
                        ) {
                            Icon(Icons.Filled.Settings, contentDescription = "Workbench Settings")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        navItems.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_${item.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        navItems.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = RaizanRoutes.PROJECTS
                    ) {
                        composable(RaizanRoutes.PROJECTS) {
                            ProjectsScreen(
                                workspace = workspace,
                                recentWorkspaces = recentWorkspaces,
                                isLoading = isLoadingApk,
                                onOpenApkClick = {
                                    openApkLauncher.launch(
                                        arrayOf(
                                            "application/vnd.android.package-archive",
                                            "application/octet-stream",
                                            "*/*"
                                        )
                                    )
                                },
                                onSelectInstalledClick = { viewModel.openInstalledAppsPicker() },
                                onSelectWorkspace = { viewModel.activateWorkspace(it) },
                                onNavigateExplorer = { navigateTo(RaizanRoutes.EXPLORER) },
                                onNavigateAiEditor = { navigateTo(RaizanRoutes.AI_EDITOR) },
                                onNavigateXml = { navigateTo(RaizanRoutes.XML_EDITOR) },
                                onNavigateSmali = { navigateTo(RaizanRoutes.SMALI_DEBUGGER) },
                                onNavigateTools = { navigateTo(RaizanRoutes.TOOLS) }
                            )
                        }

                        composable(RaizanRoutes.AI_EDITOR) {
                            AiEditorScreen(
                                workspace = workspace,
                                inspectState = aiInspectState,
                                editState = aiEditState,
                                onInspectApk = { focus -> viewModel.inspectApkWithAi(focus) },
                                onApplyEditRequest = { req -> viewModel.applyAiEditRequest(req) },
                                onRevertPatch = { change -> viewModel.revertAiPatch(change) },
                                onOpenXmlTarget = { path ->
                                    viewModel.openXmlEntry(path)
                                    navigateTo(RaizanRoutes.XML_EDITOR)
                                },
                                onOpenSmaliTarget = { navigateTo(RaizanRoutes.SMALI_DEBUGGER) },
                                onNavigateTools = { navigateTo(RaizanRoutes.TOOLS) }
                            )
                        }

                        composable(RaizanRoutes.EXPLORER) {
                            ExplorerScreen(
                                workspace = workspace,
                                hexPreview = hexPreview,
                                onOpenXml = { path ->
                                    viewModel.openXmlEntry(path)
                                    navigateTo(RaizanRoutes.XML_EDITOR)
                                },
                                onOpenDex = { navigateTo(RaizanRoutes.SMALI_DEBUGGER) },
                                onOpenSoEditor = { viewModel.openSoEditor(it) },
                                onOpenHexPreview = { viewModel.openHexPreview(it) },
                                onDismissHexPreview = { viewModel.dismissHexPreview() }
                            )
                        }

                        composable(RaizanRoutes.XML_EDITOR) {
                            XmlEditorScreen(
                                workspace = workspace,
                                selectedPath = selectedXmlPath,
                                xmlContent = xmlContent,
                                xmlOriginal = xmlOriginal,
                                validationError = xmlValidationError,
                                canUndo = canUndoXml,
                                canRedo = canRedoXml,
                                fontSizeSp = settings.editorFontSizeSp,
                                showLineNumbers = settings.showLineNumbers,
                                onSelectFile = { viewModel.openXmlEntry(it) },
                                onContentChange = { viewModel.updateXmlContent(it) },
                                onUndo = { viewModel.undoXml() },
                                onRedo = { viewModel.redoXml() },
                                onSavePatch = { viewModel.saveXmlPatch() }
                            )
                        }

                        composable(RaizanRoutes.SMALI_DEBUGGER) {
                            SmaliDebuggerScreen(
                                workspace = workspace,
                                selectedClass = selectedDexClass,
                                selectedMethodIndex = selectedMethodIndex,
                                smaliSource = smaliSource,
                                isEditMode = isSmaliEditMode,
                                debuggerState = debuggerState,
                                fontSizeSp = settings.editorFontSizeSp,
                                onSelectClass = { viewModel.selectDexClass(it) },
                                onSelectMethod = { viewModel.selectMethod(it) },
                                onUpdateSmali = { viewModel.updateSmaliSource(it) },
                                onToggleEditMode = { viewModel.toggleSmaliEditMode() },
                                onSaveSmaliPatch = { viewModel.saveSmaliPatch() },
                                onToggleBreakpoint = { viewModel.toggleBreakpoint(it) },
                                onStep = { viewModel.stepDebugger() },
                                onRunToBreakpoint = { viewModel.runDebuggerToBreakpoint() },
                                onResetDebugger = { viewModel.resetDebugger() }
                            )
                        }

                        composable(RaizanRoutes.TOOLS) {
                            ToolsScreen(
                                workspace = workspace,
                                keystores = keystores,
                                selectedKeystoreId = selectedKeystoreId,
                                pipelineState = pipelineState,
                                selectedAabInfo = selectedAabInfo,
                                isLoadingAab = isLoadingAab,
                                onSelectKeystore = { viewModel.selectKeystore(it) },
                                onCreateKeystore = { alias, cn, org, country, years, pass ->
                                    viewModel.createKeystore(alias, cn, org, country, years, pass)
                                },
                                onSignApk = { viewModel.signCurrentApk() },
                                onConvertToAab = { signBundle -> viewModel.convertCurrentApkToAab(signBundle) },
                                onPickAabFile = {
                                    openAabLauncher.launch(
                                        arrayOf("application/octet-stream", "*/*")
                                    )
                                },
                                onConvertAabToApk = { abiFilter, signApk ->
                                    viewModel.convertSelectedAabToApk(abiFilter, signApk)
                                },
                                onOpenApkInWorkbench = { path, name ->
                                    viewModel.loadApkFileIntoWorkspace(path, name)
                                    navigateTo(RaizanRoutes.EXPLORER)
                                },
                                onExportFile = { path, suggestedName ->
                                    pendingExportPath = path
                                    createExportLauncher.launch(suggestedName)
                                },
                                onShareFile = { path -> viewModel.shareOutputFile(path) },
                                onResetPipeline = { viewModel.resetPipeline() }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            settings = settings,
            onSetThemeMode = { viewModel.setThemeMode(it) },
            onSetFontSize = { viewModel.setFontSize(it) },
            onSetShowLineNumbers = { viewModel.setShowLineNumbers(it) },
            onSetAutoSign = { viewModel.setAutoSign(it) },
            onDismiss = { showSettings = false }
        )
    }

    val activeSoState = soEditorState
    if (activeSoState != null) {
        SoEditorDialog(
            state = activeSoState,
            onSetPageOffset = { viewModel.setSoPageOffset(it) },
            onApplyHexPatch = { offsetHex, hexBytes -> viewModel.patchSoHex(offsetHex, hexBytes) },
            onApplyStringPatch = { offset, maxSlot, text -> viewModel.patchSoString(offset, maxSlot, text) },
            onUndo = { viewModel.undoSoPatch() },
            onSavePatch = { viewModel.saveSoPatch() },
            onDismiss = { viewModel.closeSoEditor() }
        )
    }

    if (showInstalledAppsDialog) {
        InstalledAppsDialog(
            apps = installedApps,
            isLoading = isLoadingInstalledApps,
            onSelectApp = { viewModel.selectInstalledApp(it) },
            onDismiss = { viewModel.dismissInstalledAppsPicker() }
        )
    }
}
