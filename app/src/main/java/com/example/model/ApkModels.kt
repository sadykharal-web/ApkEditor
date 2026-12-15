package com.example.model

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class ApkEntryCategory(val label: String) {
    ALL("All"),
    MANIFEST("Manifest"),
    DEX("DEX / Smali"),
    XML("XML"),
    RESOURCES("Resources"),
    NATIVE("Native Libs"),
    ASSETS("Assets"),
    SIGNATURE("Signature"),
    OTHER("Other")
}

data class ApkArchiveEntry(
    val path: String,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val crc32: Long,
    val category: ApkEntryCategory,
    val isModified: Boolean = false
) {
    val fileName: String
        get() = path.substringAfterLast('/')

    val isXmlLike: Boolean
        get() = path.endsWith(".xml", ignoreCase = true)

    val isDex: Boolean
        get() = path.endsWith(".dex", ignoreCase = true)

    val isSo: Boolean
        get() = path.endsWith(".so", ignoreCase = true)

    val isTextReadable: Boolean
        get() = isXmlLike ||
            path.endsWith(".txt", ignoreCase = true) ||
            path.endsWith(".json", ignoreCase = true) ||
            path.endsWith(".properties", ignoreCase = true) ||
            path.endsWith(".MF", ignoreCase = true) ||
            path.endsWith(".SF", ignoreCase = true) ||
            path.endsWith(".pro", ignoreCase = true)
}

data class ApkManifestSummary(
    val packageName: String = "unknown.package",
    val versionName: String = "1.0",
    val versionCode: String = "1",
    val minSdk: String = "24",
    val targetSdk: String = "35",
    val permissions: List<String> = emptyList(),
    val activities: List<String> = emptyList(),
    val services: List<String> = emptyList(),
    val rawXml: String = ""
)

data class SmaliInstruction(
    val lineIndex: Int,
    val addressHex: String,
    val opcode: String,
    val operands: String,
    val rawLine: String,
    val comment: String = ""
)

data class DexMethodInfo(
    val name: String,
    val returnType: String,
    val parameters: List<String>,
    val accessFlags: Int,
    val registersCount: Int,
    val insCount: Int,
    val isDirect: Boolean,
    val smaliSource: String,
    val instructions: List<SmaliInstruction>
) {
    val signatureLabel: String
        get() = "$name(${parameters.joinToString(", ")}): $returnType"
}

data class DexClassInfo(
    val dexFileName: String,
    val descriptor: String,
    val superDescriptor: String,
    val accessFlags: Int,
    val classDefIndex: Int,
    val classDataOffset: Int,
    val methods: List<DexMethodInfo> = emptyList(),
    val isDisassembled: Boolean = false
) {
    val readableName: String
        get() = descriptor.removePrefix("L").removeSuffix(";").replace('/', '.')

    val simpleName: String
        get() = readableName.substringAfterLast('.')

    val packageName: String
        get() = readableName.substringBeforeLast('.', "")

    val accessLabel: String
        get() = buildList {
            if (accessFlags and 0x0001 != 0) add("public")
            if (accessFlags and 0x0002 != 0) add("private")
            if (accessFlags and 0x0004 != 0) add("protected")
            if (accessFlags and 0x0010 != 0) add("final")
            if (accessFlags and 0x0200 != 0) add("interface")
            if (accessFlags and 0x0400 != 0) add("abstract")
        }.joinToString(" ").ifEmpty { "package-private" }
}

data class SignatureInfo(
    val isSigned: Boolean = false,
    val schemeSummary: String = "Unsigned",
    val subjectDn: String = "N/A",
    val issuerDn: String = "N/A",
    val sha256Fingerprint: String = "N/A",
    val serialNumber: String = "N/A",
    val validFrom: String = "N/A",
    val validUntil: String = "N/A",
    val algorithm: String = "N/A"
)

data class ApkProjectWorkspace(
    val id: String,
    val name: String,
    val sourcePath: String,
    val fileSizeBytes: Long,
    val entries: List<ApkArchiveEntry>,
    val manifestSummary: ApkManifestSummary,
    val dexFiles: List<String>,
    val dexClasses: List<DexClassInfo>,
    val signatureInfo: SignatureInfo,
    val modifiedTextFiles: Map<String, String> = emptyMap(),
    val modifiedSmaliMethods: Map<String, String> = emptyMap(),
    val modifiedBinaryFiles: Map<String, ByteArray> = emptyMap(),
    val isSplitBaseOnly: Boolean = false,
    val lastOpenedMs: Long = System.currentTimeMillis()
) {
    val modifiedCount: Int
        get() = modifiedTextFiles.size + modifiedSmaliMethods.size + modifiedBinaryFiles.size
}

data class KeystoreProfile(
    val id: String,
    val alias: String,
    val commonName: String,
    val organization: String,
    val country: String,
    val validityYears: Int,
    val keystoreFilePath: String,
    val storePassword: String,
    val keyPassword: String,
    val isBuiltInDebug: Boolean = false
)

data class RegisterValue(
    val name: String,
    val typeDescriptor: String,
    val displayValue: String
)

data class DebuggerState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val currentLineIndex: Int = 0,
    val breakpoints: Set<Int> = emptySet(),
    val registers: Map<String, RegisterValue> = emptyMap(),
    val returnRegister: RegisterValue? = null,
    val traceLog: List<String> = emptyList(),
    val statusText: String = "Ready to step"
)

sealed interface PipelineState {
    data object Idle : PipelineState
    data class Running(
        val stageTitle: String,
        val progress: Float,
        val logs: List<String>
    ) : PipelineState

    data class Success(
        val title: String,
        val outputPath: String,
        val fileName: String,
        val outputSizeBytes: Long,
        val summary: String,
        val logs: List<String>
    ) : PipelineState

    data class Error(
        val message: String,
        val logs: List<String>
    ) : PipelineState
}

data class ElfSectionInfo(
    val name: String,
    val typeLabel: String,
    val offset: Long,
    val size: Long,
    val virtualAddress: Long
)

data class ElfStringEntry(
    val offset: Int,
    val value: String,
    val maxSlotBytes: Int
)

data class ElfHeaderInfo(
    val isValidElf: Boolean,
    val elfClass: String,
    val endianness: String,
    val machineAbi: String,
    val elfType: String,
    val entryPointHex: String,
    val sectionCount: Int,
    val programHeaderCount: Int,
    val sections: List<ElfSectionInfo>,
    val strings: List<ElfStringEntry>
)

data class SoEditorState(
    val entryPath: String,
    val originalBytes: ByteArray,
    val currentBytes: ByteArray,
    val elfInfo: ElfHeaderInfo,
    val modifiedOffsets: Set<Int> = emptySet(),
    val undoStack: List<ByteArray> = emptyList(),
    val pageOffset: Int = 0
) {
    val isDirty: Boolean
        get() = !originalBytes.contentEquals(currentBytes)
}

data class InstalledAppInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val apkPath: String,
    val apkSizeBytes: Long,
    val isSystemApp: Boolean,
    val splitCount: Int = 0
)

enum class FlawSeverity { CRITICAL, HIGH, MEDIUM, LOW }

enum class FlawCategory {
    SECURITY,
    MANIFEST,
    COMPATIBILITY,
    PERFORMANCE,
    PLAY_POLICY,
    CODE_SMALI
}

data class AiApkFlaw(
    val id: String,
    val title: String,
    val severity: FlawSeverity,
    val category: FlawCategory,
    val location: String,
    val description: String,
    val fixPrompt: String
)

enum class SuggestionImpact { HIGH, MEDIUM, LOW }

data class AiImprovementSuggestion(
    val title: String,
    val impact: SuggestionImpact,
    val description: String,
    val actionPrompt: String
)

data class AiInspectionReport(
    val workspaceId: String,
    val appName: String,
    val overallScore: Int,
    val summary: String,
    val flaws: List<AiApkFlaw>,
    val suggestions: List<AiImprovementSuggestion>,
    val analyzedAtMs: Long = System.currentTimeMillis()
)

enum class AiEditTargetType { XML, SMALI }

data class AiProposedEdit(
    val targetType: AiEditTargetType,
    val targetPath: String,
    val summary: String,
    val updatedContent: String
)

data class AiPatchChange(
    val targetType: AiEditTargetType,
    val targetPath: String,
    val summary: String,
    val beforeContent: String,
    val afterContent: String,
    val applied: Boolean,
    val errorNote: String? = null
)

data class AiEditResult(
    val requestPrompt: String,
    val explanation: String,
    val canApplyAutomatically: Boolean,
    val appliedChanges: List<AiPatchChange>,
    val postNotes: String
)

sealed interface AiInspectUiState {
    data object Idle : AiInspectUiState
    data class Loading(val status: String) : AiInspectUiState
    data class Success(val report: AiInspectionReport) : AiInspectUiState
    data class Error(val message: String) : AiInspectUiState
}

sealed interface AiEditUiState {
    data object Idle : AiEditUiState
    data class Loading(val status: String) : AiEditUiState
    data class Success(val result: AiEditResult) : AiEditUiState
    data class Error(val message: String) : AiEditUiState
}

data class AabInspectionInfo(
    val fileName: String,
    val cachedPath: String,
    val fileSizeBytes: Long,
    val modules: List<String>,
    val dexCount: Int,
    val resCount: Int,
    val nativeAbis: List<String>,
    val assetCount: Int,
    val hasBundleConfig: Boolean,
    val hasManifest: Boolean,
    val hasResourcesPb: Boolean
)


