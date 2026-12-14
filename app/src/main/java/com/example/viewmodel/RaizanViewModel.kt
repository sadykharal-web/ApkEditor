package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EditorSettings
import com.example.data.SettingsRepository
import com.example.engine.AabConverterEngine
import com.example.engine.ApkParserEngine
import com.example.engine.ApkSignerEngine
import com.example.engine.BinaryXmlDecoder
import com.example.engine.SmaliDebuggerEngine
import com.example.model.ApkProjectWorkspace
import com.example.model.DebuggerState
import com.example.model.DexClassInfo
import com.example.model.KeystoreProfile
import com.example.model.PipelineState
import com.example.model.ThemeMode
import kotlinx.coroutines.Dispatchers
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

    fun activateWorkspace(project: ApkProjectWorkspace) {
        _workspace.value = project
        _recentWorkspaces.value = (listOf(project) + _recentWorkspaces.value.filter { it.id != project.id }).take(5)
        _pipelineState.value = PipelineState.Idle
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
