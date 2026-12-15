package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EditorSettings
import com.example.data.SettingsRepository
import com.example.engine.AabConverterEngine
import com.example.engine.AiApkEditorEngine
import com.example.engine.ApkParserEngine
import com.example.engine.ApkSignerEngine
import com.example.engine.BinaryXmlDecoder
import com.example.engine.ElfSoInspector
import com.example.engine.SmaliDebuggerEngine
import com.example.model.AabInspectionInfo
import com.example.model.AiEditResult
import com.example.model.AiEditTargetType
import com.example.model.AiEditUiState
import com.example.model.AiInspectUiState
import com.example.model.AiPatchChange
import com.example.model.ApkProjectWorkspace
import com.example.model.DebuggerState
import com.example.model.DexClassInfo
import com.example.model.InstalledAppInfo
import com.example.model.KeystoreProfile
import com.example.model.PipelineState
import com.example.model.SoEditorState
import com.example.model.ThemeMode
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Stack

class RaizanViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    private val apkParser = ApkParserEngine(application)
    private val signerEngine = ApkSignerEngine(application)
    private val aabEngine = AabConverterEngine(application)
    private val aiEngine = AiApkEditorEngine()

    val settings: StateFlow<EditorSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, EditorSettings())

    private val _workspace = MutableStateFlow<ApkProjectWorkspace?>(null)
    val workspace: StateFlow<ApkProjectWorkspace?> = _workspace.asStateFlow()

    private val _recentWorkspaces = MutableStateFlow<List<ApkProjectWorkspace>>(emptyList())
    val recentWorkspaces: StateFlow<List<ApkProjectWorkspace>> = _recentWorkspaces.asStateFlow()

    private val _isLoadingApk = MutableStateFlow(false)
    val isLoadingApk: StateFlow<Boolean> = _isLoadingApk.asStateFlow()

    private val _selectedXmlPath = MutableStateFlow("AndroidManifest.xml")
    val selectedXmlPath: StateFlow<String> = _selectedXmlPath.asStateFlow()

    private val _xmlContent = MutableStateFlow("")
    val xmlContent: StateFlow<String> = _xmlContent.asStateFlow()

    private val _xmlOriginalContent = MutableStateFlow("")
    val xmlOriginalContent: StateFlow<String> = _xmlOriginalContent.asStateFlow()

    private val _xmlValidationError = MutableStateFlow<String?>(null)
    val xmlValidationError: StateFlow<String?> = _xmlValidationError.asStateFlow()

    private val xmlUndoStack = ArrayDeque<String>()
    private val xmlRedoStack = ArrayDeque<String>()

    private val _canUndoXml = MutableStateFlow(false)
    val canUndoXml: StateFlow<Boolean> = _canUndoXml.asStateFlow()

    private val _canRedoXml = MutableStateFlow(false)
    val canRedoXml: StateFlow<Boolean> = _canRedoXml.asStateFlow()

    private val _hexPreview = MutableStateFlow<Pair<String, String>?>(null)
    val hexPreview: StateFlow<Pair<String, String>?> = _hexPreview.asStateFlow()

    private val _soEditorState = MutableStateFlow<SoEditorState?>(null)
    val soEditorState: StateFlow<SoEditorState?> = _soEditorState.asStateFlow()

    private val _selectedDexClass = MutableStateFlow<DexClassInfo?>(null)
    val selectedDexClass: StateFlow<DexClassInfo?> = _selectedDexClass.asStateFlow()

    private val _selectedMethodIndex = MutableStateFlow(0)
    val selectedMethodIndex: StateFlow<Int> = _selectedMethodIndex.asStateFlow()

    private val _smaliSource = MutableStateFlow("")
    val smaliSource: StateFlow<String> = _smaliSource.asStateFlow()

    private val _isSmaliEditMode = MutableStateFlow(false)
    val isSmaliEditMode: StateFlow<Boolean> = _isSmaliEditMode.asStateFlow()

    private val _debuggerState = MutableStateFlow(DebuggerState())
    val debuggerState: StateFlow<DebuggerState> = _debuggerState.asStateFlow()

    private val _keystores = MutableStateFlow<List<KeystoreProfile>>(emptyList())
    val keystores: StateFlow<List<KeystoreProfile>> = _keystores.asStateFlow()

    private val _selectedKeystoreId = MutableStateFlow("builtin_debug")
    val selectedKeystoreId: StateFlow<String> = _selectedKeystoreId.asStateFlow()

    private val _pipelineState = MutableStateFlow<PipelineState>(PipelineState.Idle)
    val pipelineState: StateFlow<PipelineState> = _pipelineState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _isLoadingInstalledApps = MutableStateFlow(false)
    val isLoadingInstalledApps: StateFlow<Boolean> = _isLoadingInstalledApps.asStateFlow()

    private val _showInstalledAppsDialog = MutableStateFlow(false)
    val showInstalledAppsDialog: StateFlow<Boolean> = _showInstalledAppsDialog.asStateFlow()

    private val _aiInspectState = MutableStateFlow<AiInspectUiState>(AiInspectUiState.Idle)
    val aiInspectState: StateFlow<AiInspectUiState> = _aiInspectState.asStateFlow()

    private val _aiEditState = MutableStateFlow<AiEditUiState>(AiEditUiState.Idle)
    val aiEditState: StateFlow<AiEditUiState> = _aiEditState.asStateFlow()

    private val _selectedAabInfo = MutableStateFlow<AabInspectionInfo?>(null)
    val selectedAabInfo: StateFlow<AabInspectionInfo?> = _selectedAabInfo.asStateFlow()

    private val _isLoadingAab = MutableStateFlow(false)
    val isLoadingAab: StateFlow<Boolean> = _isLoadingAab.asStateFlow()

    init {
        viewModelScope.launch {
            val debugKs = signerEngine.ensureBuiltInDebugKeystore()
            _keystores.value = listOf(debugKs)
            _selectedKeystoreId.value = debugKs.id
        }
        inspectSelfApk()
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepo.setThemeMode(mode) }
    }

    fun setFontSize(sizeSp: Int) {
        viewModelScope.launch { settingsRepo.setFontSize(sizeSp) }
    }

    fun setShowLineNumbers(show: Boolean) {
        viewModelScope.launch { settingsRepo.setShowLineNumbers(show) }
    }

    fun setAutoSign(autoSign: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoSign(autoSign) }
    }

    fun importApk(uri: Uri) {
        viewModelScope.launch {
            _isLoadingApk.value = true
            try {
                val project = apkParser.importApkFromUri(uri)
                activateWorkspace(project)
                showMessage("Loaded ${project.name} (${project.entries.size} entries)")
            } catch (e: Exception) {
                showMessage("Failed to load APK: ${e.message ?: "Unknown error"}")
            } finally {
                _isLoadingApk.value = false
            }
        }
    }

    fun inspectSelfApk() {
        viewModelScope.launch {
            _isLoadingApk.value = true
            try {
                val project = apkParser.inspectInstalledSelfApk()
                activateWorkspace(project)
            } catch (e: Exception) {
                showMessage("Unable to inspect live APK: ${e.message}")
            } finally {
                _isLoadingApk.value = false
            }
        }
    }

    fun openInstalledAppsPicker() {
        _showInstalledAppsDialog.value = true
        viewModelScope.launch {
            _isLoadingInstalledApps.value = true
            try {
                _installedApps.value = apkParser.listInstalledLauncherApps()
            } catch (e: Exception) {
                showMessage("Failed to list installed apps: ${e.message}")
            } finally {
                _isLoadingInstalledApps.value = false
            }
        }
    }

    fun dismissInstalledAppsPicker() {
        _showInstalledAppsDialog.value = false
    }

    fun selectInstalledApp(app: InstalledAppInfo) {
        _showInstalledAppsDialog.value = false
        viewModelScope.launch {
            _isLoadingApk.value = true
            try {
                val project = apkParser.importInstalledAppApk(app)
                activateWorkspace(project)
                showMessage("Loaded ${app.appName} (${project.entries.size} entries)")
            } catch (e: Exception) {
                showMessage("Cannot extract ${app.appName}: ${e.message}")
            } finally {
                _isLoadingApk.value = false
            }
        }
    }

    fun activateWorkspace(project: ApkProjectWorkspace) {
        _workspace.value = project
        _recentWorkspaces.value = (listOf(project) + _recentWorkspaces.value.filter { it.id != project.id }).take(5)
        _pipelineState.value = PipelineState.Idle
        _aiInspectState.value = AiInspectUiState.Idle
        _aiEditState.value = AiEditUiState.Idle
        openXmlEntry("AndroidManifest.xml")

        val firstClass = project.dexClasses.firstOrNull()
        if (firstClass != null) {
            selectDexClass(firstClass)
        } else {
            _selectedDexClass.value = null
            _smaliSource.value = ""
        }
    }

    fun openXmlEntry(entryPath: String) {
        val current = _workspace.value ?: return
        viewModelScope.launch {
            val content = apkParser.readEntryAsText(current, entryPath)
            _selectedXmlPath.value = entryPath
            _xmlOriginalContent.value = content
            _xmlContent.value = content
            xmlUndoStack.clear()
            xmlRedoStack.clear()
            _canUndoXml.value = false
            _canRedoXml.value = false
            _xmlValidationError.value = validateXml(content)
        }
    }

    fun updateXmlContent(newContent: String) {
        if (newContent == _xmlContent.value) return
        xmlUndoStack.addLast(_xmlContent.value)
        if (xmlUndoStack.size > 40) xmlUndoStack.removeFirst()
        xmlRedoStack.clear()
        _xmlContent.value = newContent
        _canUndoXml.value = xmlUndoStack.isNotEmpty()
        _canRedoXml.value = false
        _xmlValidationError.value = validateXml(newContent)
    }

    fun undoXml() {
        if (xmlUndoStack.isEmpty()) return
        xmlRedoStack.addLast(_xmlContent.value)
        val prev = xmlUndoStack.removeLast()
        _xmlContent.value = prev
        _canUndoXml.value = xmlUndoStack.isNotEmpty()
        _canRedoXml.value = xmlRedoStack.isNotEmpty()
        _xmlValidationError.value = validateXml(prev)
    }

    fun redoXml() {
        if (xmlRedoStack.isEmpty()) return
        xmlUndoStack.addLast(_xmlContent.value)
        val next = xmlRedoStack.removeLast()
        _xmlContent.value = next
        _canUndoXml.value = xmlUndoStack.isNotEmpty()
        _canRedoXml.value = xmlRedoStack.isNotEmpty()
        _xmlValidationError.value = validateXml(next)
    }

    fun saveXmlPatch() {
        val current = _workspace.value ?: return
        val path = _selectedXmlPath.value
        val updatedText = _xmlContent.value
        val updatedMap = current.modifiedTextFiles.toMutableMap().apply {
            put(path, updatedText)
        }
        val updatedEntries = current.entries.map {
            if (it.path == path) it.copy(isModified = true) else it
        }
        val updatedManifest = if (path == "AndroidManifest.xml") {
            BinaryXmlDecoder.extractManifestSummary(updatedText)
        } else {
            current.manifestSummary
        }
        val nextWorkspace = current.copy(
            entries = updatedEntries,
            modifiedTextFiles = updatedMap,
            manifestSummary = updatedManifest,
            lastOpenedMs = System.currentTimeMillis()
        )
        _workspace.value = nextWorkspace
        _xmlOriginalContent.value = updatedText
        showMessage("Staged patch for $path")
    }

    fun openHexPreview(entryPath: String) {
        val current = _workspace.value ?: return
        viewModelScope.launch {
            val hex = apkParser.readEntryHexPreview(current, entryPath)
            _hexPreview.value = entryPath to hex
        }
    }

    fun dismissHexPreview() {
        _hexPreview.value = null
    }

    fun openSoEditor(entryPath: String) {
        val current = _workspace.value ?: return
        viewModelScope.launch {
            val bytes = apkParser.readEntryBytes(current, entryPath)
            val elfInfo = withContext(Dispatchers.Default) { ElfSoInspector.parse(bytes) }
            _soEditorState.value = SoEditorState(
                entryPath = entryPath,
                originalBytes = bytes,
                currentBytes = bytes,
                elfInfo = elfInfo
            )
        }
    }

    fun setSoPageOffset(offset: Int) {
        val state = _soEditorState.value ?: return
        val maxStart = maxOf(0, state.currentBytes.size - 16)
        val aligned = (offset.coerceIn(0, maxStart) / 16) * 16
        _soEditorState.value = state.copy(pageOffset = aligned)
    }

    fun patchSoHex(offsetHex: String, hexBytes: String) {
        val state = _soEditorState.value ?: return
        ElfSoInspector.applyHexPatch(state.currentBytes, offsetHex, hexBytes)
            .onSuccess { (updatedBytes, newlyModified) ->
                val newElf = ElfSoInspector.parse(updatedBytes)
                val firstOff = newlyModified.minOrNull() ?: state.pageOffset
                val alignedPage = ((firstOff / 512) * 512).coerceAtLeast(0)
                _soEditorState.value = state.copy(
                    currentBytes = updatedBytes,
                    elfInfo = newElf,
                    modifiedOffsets = state.modifiedOffsets + newlyModified,
                    undoStack = (state.undoStack + listOf(state.currentBytes)).takeLast(20),
                    pageOffset = alignedPage
                )
                showMessage("Patched ${newlyModified.size} byte(s) at $offsetHex")
            }
            .onFailure { err ->
                showMessage(err.message ?: "Invalid hex patch")
            }
    }

    fun patchSoString(offset: Int, maxSlotBytes: Int, newText: String) {
        val state = _soEditorState.value ?: return
        ElfSoInspector.applyStringPatch(state.currentBytes, offset, maxSlotBytes, newText)
            .onSuccess { (updatedBytes, newlyModified) ->
                val newElf = ElfSoInspector.parse(updatedBytes)
                _soEditorState.value = state.copy(
                    currentBytes = updatedBytes,
                    elfInfo = newElf,
                    modifiedOffsets = state.modifiedOffsets + newlyModified,
                    undoStack = (state.undoStack + listOf(state.currentBytes)).takeLast(20),
                    pageOffset = ((offset / 512) * 512).coerceAtLeast(0)
                )
                showMessage("Patched string at 0x${offset.toString(16)}")
            }
            .onFailure { err ->
                showMessage(err.message ?: "String patch failed")
            }
    }

    fun undoSoPatch() {
        val state = _soEditorState.value ?: return
        if (state.undoStack.isEmpty()) return
        val prev = state.undoStack.last()
        val newElf = ElfSoInspector.parse(prev)
        _soEditorState.value = state.copy(
            currentBytes = prev,
            elfInfo = newElf,
            undoStack = state.undoStack.dropLast(1)
        )
    }

    fun saveSoPatch() {
        val current = _workspace.value ?: return
        val state = _soEditorState.value ?: return
        val updatedBinaries = current.modifiedBinaryFiles.toMutableMap().apply {
            put(state.entryPath, state.currentBytes)
        }
        val updatedEntries = current.entries.map {
            if (it.path == state.entryPath) {
                it.copy(isModified = true, uncompressedSize = state.currentBytes.size.toLong())
            } else {
                it
            }
        }
        _workspace.value = current.copy(
            entries = updatedEntries,
            modifiedBinaryFiles = updatedBinaries,
            lastOpenedMs = System.currentTimeMillis()
        )
        _soEditorState.value = null
        showMessage("Staged native patch for ${state.entryPath.substringAfterLast('/')}")
    }

    fun closeSoEditor() {
        _soEditorState.value = null
    }

    fun selectDexClass(classInfo: DexClassInfo) {
        val current = _workspace.value ?: return
        viewModelScope.launch {
            val disassembled = if (classInfo.isDisassembled) {
                classInfo
            } else {
                apkParser.disassembleClass(current, classInfo)
            }
            // Cache disassembled class in workspace
            val updatedClasses = current.dexClasses.map {
                if (it.descriptor == disassembled.descriptor && it.dexFileName == disassembled.dexFileName) {
                    disassembled
                } else {
                    it
                }
            }
            _workspace.value = current.copy(dexClasses = updatedClasses)
            _selectedDexClass.value = disassembled
            selectMethod(0, disassembled)
        }
    }

    fun selectMethod(index: Int, classOverride: DexClassInfo? = null) {
        val cls = classOverride ?: _selectedDexClass.value ?: return
        val ws = _workspace.value ?: return
        if (cls.methods.isEmpty()) {
            _selectedMethodIndex.value = 0
            _smaliSource.value = ".class ${cls.descriptor}\n.super ${cls.superDescriptor}\n\n# No methods defined in class_data_item"
            _debuggerState.value = DebuggerState(statusText = "No executable methods")
            return
        }
        val safeIdx = index.coerceIn(0, cls.methods.lastIndex)
        _selectedMethodIndex.value = safeIdx
        val method = cls.methods[safeIdx]
        val patchKey = "${cls.descriptor}->${method.name}"
        val source = ws.modifiedSmaliMethods[patchKey] ?: method.smaliSource
        _smaliSource.value = source
        _debuggerState.value = SmaliDebuggerEngine.initialize(source.lines())
    }

    fun updateSmaliSource(newSmali: String) {
        _smaliSource.value = newSmali
    }

    fun toggleSmaliEditMode() {
        val next = !_isSmaliEditMode.value
        _isSmaliEditMode.value = next
        if (!next) {
            // Re-sync debugger with edited lines
            _debuggerState.value = SmaliDebuggerEngine.initialize(
                _smaliSource.value.lines(),
                _debuggerState.value.breakpoints
            )
        }
    }

    fun saveSmaliPatch() {
        val ws = _workspace.value ?: return
        val cls = _selectedDexClass.value ?: return
        val method = cls.methods.getOrNull(_selectedMethodIndex.value) ?: return
        val patchKey = "${cls.descriptor}->${method.name}"
        val updated = ws.modifiedSmaliMethods.toMutableMap().apply {
            put(patchKey, _smaliSource.value)
        }
        _workspace.value = ws.copy(modifiedSmaliMethods = updated)
        _isSmaliEditMode.value = false
        _debuggerState.value = SmaliDebuggerEngine.initialize(_smaliSource.value.lines(), _debuggerState.value.breakpoints)
        showMessage("Saved Smali patch for ${cls.simpleName}.${method.name}")
    }

    fun toggleBreakpoint(lineIndex: Int) {
        val current = _debuggerState.value
        val updated = if (lineIndex in current.breakpoints) {
            current.breakpoints - lineIndex
        } else {
            current.breakpoints + lineIndex
        }
        _debuggerState.value = current.copy(breakpoints = updated)
    }

    fun stepDebugger() {
        val lines = _smaliSource.value.lines()
        _debuggerState.value = SmaliDebuggerEngine.stepOnce(lines, _debuggerState.value)
    }

    fun runDebuggerToBreakpoint() {
        val lines = _smaliSource.value.lines()
        _debuggerState.value = SmaliDebuggerEngine.runUntilBreakpoint(lines, _debuggerState.value)
    }

    fun resetDebugger() {
        val lines = _smaliSource.value.lines()
        _debuggerState.value = SmaliDebuggerEngine.initialize(lines, _debuggerState.value.breakpoints)
    }

    fun selectKeystore(id: String) {
        _selectedKeystoreId.value = id
    }

    fun createKeystore(
        alias: String,
        commonName: String,
        organization: String,
        country: String,
        validityYears: Int,
        password: String
    ) {
        viewModelScope.launch {
            try {
                val created = signerEngine.createCustomKeystore(
                    alias = alias,
                    commonName = commonName,
                    organization = organization,
                    country = country,
                    validityYears = validityYears,
                    password = password
                )
                _keystores.value = _keystores.value + created
                _selectedKeystoreId.value = created.id
                showMessage("Generated RSA-2048 keystore '${created.alias}'")
            } catch (e: Exception) {
                showMessage("Keystore creation failed: ${e.message}")
            }
        }
    }

    fun signCurrentApk() {
        val ws = _workspace.value ?: return
        val profile = _keystores.value.firstOrNull { it.id == _selectedKeystoreId.value } ?: return
        viewModelScope.launch {
            val liveLogs = mutableListOf<String>()
            _pipelineState.value = PipelineState.Running("Signing APK...", 0.05f, emptyList())
            try {
                val (outFile, _) = signerEngine.rebuildAndSignApk(ws, profile) { msg, p ->
                    liveLogs.add(msg)
                    _pipelineState.value = PipelineState.Running(msg, p, liveLogs.toList())
                }
                _pipelineState.value = PipelineState.Success(
                    title = "APK Rebuilt & Signed",
                    outputPath = outFile.absolutePath,
                    fileName = outFile.name,
                    outputSizeBytes = outFile.length(),
                    summary = "Signed with '${profile.alias}' (SHA256withRSA) • ${ws.modifiedCount} patch(es) applied",
                    logs = liveLogs
                )
            } catch (e: Exception) {
                _pipelineState.value = PipelineState.Error(
                    message = e.message ?: "APK signing failed",
                    logs = liveLogs
                )
            }
        }
    }

    fun convertCurrentApkToAab(signBundle: Boolean) {
        val ws = _workspace.value ?: return
        val profile = _keystores.value.firstOrNull { it.id == _selectedKeystoreId.value }
        viewModelScope.launch {
            val liveLogs = mutableListOf<String>()
            _pipelineState.value = PipelineState.Running("Converting APK to AAB...", 0.05f, emptyList())
            try {
                val (outAab, _) = aabEngine.convertApkToAab(ws, signBundle, profile) { msg, p ->
                    liveLogs.add(msg)
                    _pipelineState.value = PipelineState.Running(msg, p, liveLogs.toList())
                }
                _pipelineState.value = PipelineState.Success(
                    title = "APK Converted to AAB",
                    outputPath = outAab.absolutePath,
                    fileName = outAab.name,
                    outputSizeBytes = outAab.length(),
                    summary = "Generated Android App Bundle (${outAab.length() / 1024} KB) with BundleConfig.pb",
                    logs = liveLogs
                )
            } catch (e: Exception) {
                _pipelineState.value = PipelineState.Error(
                    message = e.message ?: "AAB conversion failed",
                    logs = liveLogs
                )
            }
        }
    }

    fun importAabForConversion(uri: Uri) {
        viewModelScope.launch {
            _isLoadingAab.value = true
            try {
                val info = aabEngine.inspectAabFromUri(uri)
                _selectedAabInfo.value = info
                _pipelineState.value = PipelineState.Idle
                showMessage("Loaded AAB: ${info.fileName} (${info.modules.size} module(s))")
            } catch (e: Exception) {
                showMessage("Failed to inspect AAB: ${e.message ?: "Invalid bundle"}")
            } finally {
                _isLoadingAab.value = false
            }
        }
    }

    fun convertSelectedAabToApk(selectedAbiFilter: String?, signApk: Boolean) {
        val aabInfo = _selectedAabInfo.value ?: return
        val profile = _keystores.value.firstOrNull { it.id == _selectedKeystoreId.value }
        viewModelScope.launch {
            val liveLogs = mutableListOf<String>()
            _pipelineState.value = PipelineState.Running("Converting AAB to APK...", 0.05f, emptyList())
            try {
                val (outApk, _) = aabEngine.convertAabToApk(
                    aabInfo = aabInfo,
                    selectedAbiFilter = selectedAbiFilter,
                    signApk = signApk,
                    signingProfile = profile
                ) { msg, p ->
                    liveLogs.add(msg)
                    _pipelineState.value = PipelineState.Running(msg, p, liveLogs.toList())
                }
                val abiLabel = selectedAbiFilter ?: "Universal"
                _pipelineState.value = PipelineState.Success(
                    title = "AAB Converted to APK ($abiLabel)",
                    outputPath = outApk.absolutePath,
                    fileName = outApk.name,
                    outputSizeBytes = outApk.length(),
                    summary = "Generated ${outApk.name} (${outApk.length() / 1024} KB)${if (signApk) " • Signed RSA-2048" else ""}",
                    logs = liveLogs
                )
            } catch (e: Exception) {
                _pipelineState.value = PipelineState.Error(
                    message = e.message ?: "AAB to APK conversion failed",
                    logs = liveLogs
                )
            }
        }
    }

    fun loadApkFileIntoWorkspace(filePath: String, displayName: String) {
        viewModelScope.launch {
            _isLoadingApk.value = true
            try {
                val src = File(filePath)
                require(src.exists()) { "APK file not found." }
                val id = java.util.UUID.randomUUID().toString().take(8)
                val ws = apkParser.inspectApkFile(src, id, displayName)
                activateWorkspace(ws)
                showMessage("Opened $displayName in workbench")
            } catch (e: Exception) {
                showMessage("Unable to open APK: ${e.message}")
            } finally {
                _isLoadingApk.value = false
            }
        }
    }

    fun exportOutputToSaf(sourcePath: String, destinationUri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val src = File(sourcePath)
                    getApplication<Application>().contentResolver.openOutputStream(destinationUri)?.use { out ->
                        FileInputStream(src).use { input ->
                            input.copyTo(out)
                        }
                    } ?: error("Cannot open output URI")
                }
                showMessage("Exported file successfully")
            } catch (e: Exception) {
                showMessage("Export failed: ${e.message}")
            }
        }
    }

    fun shareOutputFile(sourcePath: String) {
        val ctx = getApplication<Application>()
        val file = File(sourcePath)
        if (!file.exists()) {
            showMessage("Output file no longer exists")
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val mime = if (file.name.endsWith(".aab")) "application/octet-stream" else "application/vnd.android.package-archive"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(intent, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun resetPipeline() {
        _pipelineState.value = PipelineState.Idle
    }

    fun inspectApkWithAi(focusArea: String) {
        val ws = _workspace.value ?: return
        viewModelScope.launch {
            _aiInspectState.value = AiInspectUiState.Loading("Preparing APK snapshot...")
            try {
                val appCtx = getApplication<Application>()
                if (FirebaseApp.getApps(appCtx).isEmpty() && FirebaseApp.initializeApp(appCtx) == null) {
                    _aiInspectState.value = AiInspectUiState.Error(
                        "Firebase is not initialized in this APK build. Make sure app/google-services.json is included when building (or generate the APK from AI Studio)."
                    )
                    return@launch
                }
                val manifestXml = apkParser.readEntryAsText(ws, "AndroidManifest.xml")
                val report = aiEngine.inspectWorkspace(
                    workspace = ws,
                    manifestXml = manifestXml,
                    activeXmlPath = _selectedXmlPath.value,
                    activeXmlContent = _xmlContent.value,
                    activeDexClass = _selectedDexClass.value,
                    activeSmaliSource = _smaliSource.value,
                    focusArea = focusArea,
                    onStatusUpdate = { status ->
                        _aiInspectState.value = AiInspectUiState.Loading(status)
                    }
                )
                _aiInspectState.value = AiInspectUiState.Success(report)
                showMessage("AI inspection ready: ${report.flaws.size} flaws, ${report.suggestions.size} suggestions")
            } catch (e: TimeoutCancellationException) {
                Log.e("RaizanAi", "AI inspection timed out", e)
                _aiInspectState.value = AiInspectUiState.Error(
                    "AI inspection timed out after fallback attempt. Please try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("RaizanAi", "AI inspection failed", e)
                _aiInspectState.value = AiInspectUiState.Error(
                    formatAiError(e, "AI inspection failed.")
                )
            }
        }
    }

    fun applyAiEditRequest(userRequest: String) {
        val ws = _workspace.value ?: return
        val trimmed = userRequest.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            _aiEditState.value = AiEditUiState.Loading("Analyzing request & workspace files...")
            try {
                val appCtx = getApplication<Application>()
                if (FirebaseApp.getApps(appCtx).isEmpty() && FirebaseApp.initializeApp(appCtx) == null) {
                    _aiEditState.value = AiEditUiState.Error(
                        "Firebase is not initialized in this APK build. Make sure app/google-services.json is included when building (or generate the APK from AI Studio)."
                    )
                    return@launch
                }
                val manifestXml = apkParser.readEntryAsText(ws, "AndroidManifest.xml")
                val activeClass = _selectedDexClass.value
                val activeMethod = activeClass?.methods?.getOrNull(_selectedMethodIndex.value)
                val activeSmaliKey = if (activeClass != null && activeMethod != null) {
                    "${activeClass.descriptor}->${activeMethod.name}"
                } else {
                    null
                }

                val bundle = aiEngine.generateRequestedEdits(
                    userRequest = trimmed,
                    workspace = ws,
                    manifestXml = manifestXml,
                    activeXmlPath = _selectedXmlPath.value,
                    activeXmlContent = _xmlContent.value,
                    activeSmaliKey = activeSmaliKey,
                    activeSmaliSource = _smaliSource.value,
                    onStatusUpdate = { status ->
                        _aiEditState.value = AiEditUiState.Loading(status)
                    }
                )

                var updatedWs = _workspace.value ?: ws
                val textMap = updatedWs.modifiedTextFiles.toMutableMap()
                val smaliMap = updatedWs.modifiedSmaliMethods.toMutableMap()
                val appliedList = mutableListOf<AiPatchChange>()

                for (edit in bundle.edits) {
                    when (edit.targetType) {
                        AiEditTargetType.XML -> {
                            val before = apkParser.readEntryAsText(updatedWs, edit.targetPath)
                            val xmlErr = validateXml(edit.updatedContent)
                            if (xmlErr == null) {
                                textMap[edit.targetPath] = edit.updatedContent
                                if (edit.targetPath == _selectedXmlPath.value) {
                                    _xmlContent.value = edit.updatedContent
                                    _xmlOriginalContent.value = edit.updatedContent
                                    _xmlValidationError.value = null
                                }
                                appliedList.add(
                                    AiPatchChange(
                                        targetType = AiEditTargetType.XML,
                                        targetPath = edit.targetPath,
                                        summary = edit.summary,
                                        beforeContent = before,
                                        afterContent = edit.updatedContent,
                                        applied = true
                                    )
                                )
                            } else {
                                appliedList.add(
                                    AiPatchChange(
                                        targetType = AiEditTargetType.XML,
                                        targetPath = edit.targetPath,
                                        summary = edit.summary,
                                        beforeContent = before,
                                        afterContent = edit.updatedContent,
                                        applied = false,
                                        errorNote = "Skipped invalid XML: $xmlErr"
                                    )
                                )
                            }
                        }

                        AiEditTargetType.SMALI -> {
                            val before = smaliMap[edit.targetPath] ?: _smaliSource.value
                            smaliMap[edit.targetPath] = edit.updatedContent
                            if (edit.targetPath == activeSmaliKey) {
                                _smaliSource.value = edit.updatedContent
                                _debuggerState.value = SmaliDebuggerEngine.initialize(
                                    edit.updatedContent.lines(),
                                    _debuggerState.value.breakpoints
                                )
                            }
                            appliedList.add(
                                AiPatchChange(
                                    targetType = AiEditTargetType.SMALI,
                                    targetPath = edit.targetPath,
                                    summary = edit.summary,
                                    beforeContent = before,
                                    afterContent = edit.updatedContent,
                                    applied = true
                                )
                            )
                        }
                    }
                }

                val patchedXmlPaths = appliedList
                    .filter { it.applied && it.targetType == AiEditTargetType.XML }
                    .map { it.targetPath }
                    .toSet()

                val nextEntries = updatedWs.entries.map { entry ->
                    if (entry.path in patchedXmlPaths) entry.copy(isModified = true) else entry
                }
                val newManifestSummary = textMap["AndroidManifest.xml"]?.let {
                    BinaryXmlDecoder.extractManifestSummary(it)
                } ?: updatedWs.manifestSummary

                updatedWs = updatedWs.copy(
                    entries = nextEntries,
                    modifiedTextFiles = textMap,
                    modifiedSmaliMethods = smaliMap,
                    manifestSummary = newManifestSummary,
                    lastOpenedMs = System.currentTimeMillis()
                )
                _workspace.value = updatedWs

                val appliedCount = appliedList.count { it.applied }
                _aiEditState.value = AiEditUiState.Success(
                    AiEditResult(
                        requestPrompt = trimmed,
                        explanation = bundle.explanation,
                        canApplyAutomatically = bundle.canApplyAutomatically,
                        appliedChanges = appliedList,
                        postNotes = bundle.postNotes
                    )
                )
                if (appliedCount > 0) {
                    showMessage("AI staged $appliedCount modification(s) in workspace")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e("RaizanAi", "AI edit request timed out", e)
                _aiEditState.value = AiEditUiState.Error(
                    "AI edit timed out after fallback attempt. Please try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("RaizanAi", "AI edit failed", e)
                _aiEditState.value = AiEditUiState.Error(
                    formatAiError(e, "AI edit request failed.")
                )
            }
        }
    }

    private fun formatAiError(e: Exception, fallback: String): String {
        val raw = e.localizedMessage?.takeIf { it.isNotBlank() } ?: fallback
        return if (raw.contains("App Check", ignoreCase = true) || raw.contains("token is invalid", ignoreCase = true)) {
            "$raw\n\nSideloaded Debug APKs outside AI Studio generate an unregistered debug token. Use AI Studio's emulator or a Release APK (reCAPTCHA Enterprise)."
        } else {
            raw
        }
    }

    fun revertAiPatch(change: AiPatchChange) {
        val ws = _workspace.value ?: return
        when (change.targetType) {
            AiEditTargetType.XML -> {
                val textMap = ws.modifiedTextFiles.toMutableMap()
                textMap[change.targetPath] = change.beforeContent
                if (change.targetPath == _selectedXmlPath.value) {
                    _xmlContent.value = change.beforeContent
                    _xmlOriginalContent.value = change.beforeContent
                    _xmlValidationError.value = validateXml(change.beforeContent)
                }
                val nextManifest = if (change.targetPath == "AndroidManifest.xml") {
                    BinaryXmlDecoder.extractManifestSummary(change.beforeContent)
                } else {
                    ws.manifestSummary
                }
                _workspace.value = ws.copy(
                    modifiedTextFiles = textMap,
                    manifestSummary = nextManifest,
                    lastOpenedMs = System.currentTimeMillis()
                )
            }

            AiEditTargetType.SMALI -> {
                val smaliMap = ws.modifiedSmaliMethods.toMutableMap()
                smaliMap[change.targetPath] = change.beforeContent
                val activeClass = _selectedDexClass.value
                val activeMethod = activeClass?.methods?.getOrNull(_selectedMethodIndex.value)
                val activeKey = if (activeClass != null && activeMethod != null) {
                    "${activeClass.descriptor}->${activeMethod.name}"
                } else null
                if (change.targetPath == activeKey) {
                    _smaliSource.value = change.beforeContent
                    _debuggerState.value = SmaliDebuggerEngine.initialize(
                        change.beforeContent.lines(),
                        _debuggerState.value.breakpoints
                    )
                }
                _workspace.value = ws.copy(
                    modifiedSmaliMethods = smaliMap,
                    lastOpenedMs = System.currentTimeMillis()
                )
            }
        }

        val currentEditState = _aiEditState.value
        if (currentEditState is AiEditUiState.Success) {
            val updatedChanges = currentEditState.result.appliedChanges.map {
                if (it.targetPath == change.targetPath && it.afterContent == change.afterContent) {
                    it.copy(applied = false, errorNote = "Reverted to previous version")
                } else {
                    it
                }
            }
            _aiEditState.value = AiEditUiState.Success(
                currentEditState.result.copy(appliedChanges = updatedChanges)
            )
        }
        showMessage("Reverted AI patch for ${change.targetPath}")
    }

    private fun validateXml(xml: String): String? {
        if (xml.isBlank()) return "XML document is empty"
        val stack = Stack<String>()
        val tagRegex = Regex("<(/?)([A-Za-z0-9_.:-]+)([^>]*)>")
        val clean = xml.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<\\?.*?\\?>", RegexOption.DOT_MATCHES_ALL), "")

        for (match in tagRegex.findAll(clean)) {
            val isClosing = match.groupValues[1] == "/"
            val name = match.groupValues[2]
            val tail = match.groupValues[3].trimEnd()
            val isSelfClosing = tail.endsWith("/")
            if (isSelfClosing) continue
            if (isClosing) {
                if (stack.isEmpty()) return "Unexpected closing tag </$name>"
                val top = stack.pop()
                if (top != name) return "Mismatched tag: expected </$top> but found </$name>"
            } else {
                stack.push(name)
            }
        }
        return if (stack.isNotEmpty()) "Unclosed tag <${stack.peek()}>" else null
    }
}
