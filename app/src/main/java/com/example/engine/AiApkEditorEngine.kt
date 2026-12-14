package com.example.engine

import android.util.Log
import com.example.model.AiApkFlaw
import com.example.model.AiEditTargetType
import com.example.model.AiImprovementSuggestion
import com.example.model.AiInspectionReport
import com.example.model.AiProposedEdit
import com.example.model.ApkEntryCategory
import com.example.model.ApkProjectWorkspace
import com.example.model.DexClassInfo
import com.example.model.FlawCategory
import com.example.model.FlawSeverity
import com.example.model.SuggestionImpact
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AiApkEditorEngine"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class AiGeneratedEditBundle(
    val explanation: String,
    val canApplyAutomatically: Boolean,
    val edits: List<AiProposedEdit>,
    val postNotes: String
)

/**
 * Gemini-powered APK Inspector & Auto-Editor backed by Firebase AI Logic.
 * Uses structured JSON schemas, streaming responses, and split-timeout failover.
 */
class AiApkEditorEngine {

    private val inspectSchema = Schema.obj(
        properties = mapOf(
            "overallScore" to Schema.integer(description = "Overall APK health score from 0 to 100"),
            "summary" to Schema.string(description = "Concise inspection summary covering security, manifest, compatibility, and performance"),
            "flaws" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "id" to Schema.string(description = "Short ID like FLAW-1"),
                        "title" to Schema.string(description = "Clear flaw title"),
                        "severity" to Schema.enumeration(listOf("CRITICAL", "HIGH", "MEDIUM", "LOW")),
                        "category" to Schema.enumeration(
                            listOf("SECURITY", "MANIFEST", "COMPATIBILITY", "PERFORMANCE", "PLAY_POLICY", "CODE_SMALI")
                        ),
                        "location" to Schema.string(description = "File path, component, or APK section"),
                        "description" to Schema.string(description = "Why this is a flaw and its real impact"),
                        "fixPrompt" to Schema.string(description = "Direct actionable instruction to fix this flaw")
                    )
                ),
                description = "List of concrete flaws found in the inspected APK"
            ),
            "suggestions" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "Improvement suggestion title"),
                        "impact" to Schema.enumeration(listOf("HIGH", "MEDIUM", "LOW")),
                        "description" to Schema.string(description = "Practical explanation of the improvement"),
                        "actionPrompt" to Schema.string(description = "Direct instruction to apply this improvement")
                    )
                ),
                description = "Actionable suggestions to improve quality, security, size, and Play compliance"
            )
        )
    )

    private val editSchema = Schema.obj(
        properties = mapOf(
            "explanation" to Schema.string(description = "Clear explanation of the edits applied or why manual work is needed"),
            "canApplyAutomatically" to Schema.boolean(description = "True if valid XML or Smali edits were generated"),
            "edits" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "targetType" to Schema.enumeration(listOf("XML", "SMALI")),
                        "targetPath" to Schema.string(description = "Exact path such as AndroidManifest.xml or ClassDescriptor->methodName"),
                        "summary" to Schema.string(description = "Short description of the modification"),
                        "updatedContent" to Schema.string(description = "Complete updated XML or Smali file content")
                    )
                ),
                description = "List of complete updated files ready to stage into the APK workspace"
            ),
            "postNotes" to Schema.string(description = "Follow-up reminder such as rebuilding and re-signing the APK")
        )
    )

    private val inspectSystemInstruction = content {
        text(
            "You are Raizan APK AI Inspector, a senior Android security, manifest, Play Policy, and APK optimization auditor. " +
                "Analyze ONLY real evidence from the provided APK metadata, manifest XML, archive entries, native libs, and DEX/Smali context. " +
                "List specific, concrete flaws and practical improvement suggestions. Never invent files or permissions not present in the snapshot. " +
                "Each fixPrompt and actionPrompt must be clear and ready to execute by an automated XML/Smali editor."
        )
    }

    private val editSystemInstruction = content {
        text(
            "You are Raizan APK Auto-Editor. You modify Android APK workspace files (XML files such as AndroidManifest.xml, or disassembled Smali methods) " +
                "precisely as requested by the user (supporting English, Roman Urdu, and Urdu requests). " +
                "When targetType is XML, return the COMPLETE, valid, well-formed XML file content preserving existing namespaces and unrelated tags. " +
                "When targetType is SMALI, return the COMPLETE updated Smali method body preserving valid registers and labels. " +
                "Use the exact targetPath provided in the workspace context. If the request requires modifying compiled native .so machine code or binary assets " +
                "that cannot be changed via XML/Smali, set canApplyAutomatically to false and return an empty edits list with a helpful explanation."
        )
    }

    private fun buildInspectModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = inspectSystemInstruction,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = inspectSchema
                maxOutputTokens = 8192
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildEditModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = editSystemInstruction,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = editSchema
                maxOutputTokens = 8192
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryInspectModel by lazy {
        buildInspectModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }

    private val fallbackInspectModel by lazy {
        buildInspectModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val primaryEditModel by lazy {
        buildEditModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }

    private val fallbackEditModel by lazy {
        buildEditModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun inspectWorkspace(
        workspace: ApkProjectWorkspace,
        manifestXml: String,
        activeXmlPath: String,
        activeXmlContent: String,
        activeDexClass: DexClassInfo?,
        activeSmaliSource: String,
        focusArea: String,
        onStatusUpdate: (String) -> Unit
    ): AiInspectionReport {
        val prompt = buildInspectionPrompt(
            workspace = workspace,
            manifestXml = manifestXml,
            activeXmlPath = activeXmlPath,
            activeXmlContent = activeXmlContent,
            activeDexClass = activeDexClass,
            activeSmaliSource = activeSmaliSource,
            focusArea = focusArea
        )

        val jsonString = runWithFallback(primaryInspectModel, fallbackInspectModel) { model ->
            onStatusUpdate("Analyzing APK structure & manifest with Gemini...")
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onStatusUpdate("Streaming audit findings (${buffer.length} chars)...")
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            error("Gemini returned an empty inspection response.")
        }

        val json = JSONObject(jsonString)
        val overallScore = json.optInt("overallScore", 70).coerceIn(0, 100)
        val summary = json.optString("summary", "Inspection completed.")

        val flawsJson = json.optJSONArray("flaws")
        val flaws = buildList {
            if (flawsJson != null) {
                for (i in 0 until flawsJson.length()) {
                    val item = flawsJson.optJSONObject(i) ?: continue
                    add(
                        AiApkFlaw(
                            id = item.optString("id", "FLAW-${i + 1}"),
                            title = item.optString("title", "Issue ${i + 1}"),
                            severity = parseSeverity(item.optString("severity")),
                            category = parseCategory(item.optString("category")),
                            location = item.optString("location", "AndroidManifest.xml"),
                            description = item.optString("description", ""),
                            fixPrompt = item.optString("fixPrompt", "")
                        )
                    )
                }
            }
        }

        val suggestionsJson = json.optJSONArray("suggestions")
        val suggestions = buildList {
            if (suggestionsJson != null) {
                for (i in 0 until suggestionsJson.length()) {
                    val item = suggestionsJson.optJSONObject(i) ?: continue
                    add(
                        AiImprovementSuggestion(
                            title = item.optString("title", "Suggestion ${i + 1}"),
                            impact = parseImpact(item.optString("impact")),
                            description = item.optString("description", ""),
                            actionPrompt = item.optString("actionPrompt", "")
                        )
                    )
                }
            }
        }

        return AiInspectionReport(
            workspaceId = workspace.id,
            appName = workspace.name,
            overallScore = overallScore,
            summary = summary,
            flaws = flaws,
            suggestions = suggestions
        )
    }

    suspend fun generateRequestedEdits(
        userRequest: String,
        workspace: ApkProjectWorkspace,
        manifestXml: String,
        activeXmlPath: String,
        activeXmlContent: String,
        activeSmaliKey: String?,
        activeSmaliSource: String,
        onStatusUpdate: (String) -> Unit
    ): AiGeneratedEditBundle {
        val prompt = buildEditPrompt(
            userRequest = userRequest,
            workspace = workspace,
            manifestXml = manifestXml,
            activeXmlPath = activeXmlPath,
            activeXmlContent = activeXmlContent,
            activeSmaliKey = activeSmaliKey,
            activeSmaliSource = activeSmaliSource
        )

        val jsonString = runWithFallback(primaryEditModel, fallbackEditModel) { model ->
            onStatusUpdate("Drafting APK patch with Gemini...")
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onStatusUpdate("Generating updated XML / Smali (${buffer.length} chars)...")
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            error("Gemini returned an empty edit response.")
        }

        val json = JSONObject(jsonString)
        val explanation = json.optString("explanation", "Completed requested analysis.")
        val canApply = json.optBoolean("canApplyAutomatically", false)
        val postNotes = json.optString("postNotes", "Rebuild and re-sign the APK in Sign/AAB to finalize.")
        val editsArray = json.optJSONArray("edits")

        val edits = buildList {
            if (editsArray != null) {
                for (i in 0 until editsArray.length()) {
                    val obj = editsArray.optJSONObject(i) ?: continue
                    val targetType = when (obj.optString("targetType").uppercase()) {
                        "SMALI" -> AiEditTargetType.SMALI
                        else -> AiEditTargetType.XML
                    }
                    val targetPath = obj.optString("targetPath").trim()
                    val summary = obj.optString("summary", "Updated $targetPath")
                    val updatedContent = obj.optString("updatedContent")
                    if (targetPath.isNotEmpty() && updatedContent.isNotBlank()) {
                        add(
                            AiProposedEdit(
                                targetType = targetType,
                                targetPath = targetPath,
                                summary = summary,
                                updatedContent = updatedContent
                            )
                        )
                    }
                }
            }
        }

        return AiGeneratedEditBundle(
            explanation = explanation,
            canApplyAutomatically = canApply && edits.isNotEmpty(),
            edits = edits,
            postNotes = postNotes
        )
    }

    private fun buildInspectionPrompt(
        workspace: ApkProjectWorkspace,
        manifestXml: String,
        activeXmlPath: String,
        activeXmlContent: String,
        activeDexClass: DexClassInfo?,
        activeSmaliSource: String,
        focusArea: String
    ): String {
        val ms = workspace.manifestSummary
        val nativeLibs = workspace.entries.filter { it.category == ApkEntryCategory.NATIVE }
        val abis = nativeLibs.mapNotNull { it.path.split('/').getOrNull(1) }.distinct()
        val largestEntries = workspace.entries
            .sortedByDescending { it.uncompressedSize }
            .take(8)
            .joinToString("\n") { "  - ${it.path} (${it.uncompressedSize / 1024} KB)" }
        val xmlFiles = workspace.entries
            .filter { it.isXmlLike }
            .take(25)
            .joinToString(", ") { it.path }
        val sampleClasses = workspace.dexClasses
            .take(30)
            .joinToString(", ") { it.readableName }

        return buildString {
            appendLine("AUDIT FOCUS: $focusArea")
            appendLine("APK NAME: ${workspace.name}")
            appendLine("PACKAGE: ${ms.packageName}")
            appendLine("VERSION: ${ms.versionName} (code ${ms.versionCode})")
            appendLine("SDK: minSdk=${ms.minSdk}, targetSdk=${ms.targetSdk}")
            appendLine("SIZE: ${workspace.fileSizeBytes / 1024} KB (${workspace.entries.size} ZIP entries)")
            appendLine("SIGNATURE: signed=${workspace.signatureInfo.isSigned}, scheme=${workspace.signatureInfo.schemeSummary}, alg=${workspace.signatureInfo.algorithm}")
            appendLine("PERMISSIONS (${ms.permissions.size}): ${ms.permissions.joinToString(", ").ifEmpty { "none" }}")
            appendLine("ACTIVITIES (${ms.activities.size}): ${ms.activities.take(12).joinToString(", ")}")
            appendLine("SERVICES (${ms.services.size}): ${ms.services.take(12).joinToString(", ")}")
            appendLine("DEX FILES (${workspace.dexFiles.size}): ${workspace.dexFiles.joinToString(", ")}")
            appendLine("NATIVE LIBS (${nativeLibs.size}) ABIs=${abis.joinToString(", ").ifEmpty { "none" }}")
            appendLine("STAGED PATCHES: ${workspace.modifiedCount}")
            appendLine("LARGEST ARCHIVE ENTRIES:\n$largestEntries")
            appendLine("XML FILES SAMPLE: $xmlFiles")
            appendLine("DEX CLASSES SAMPLE: $sampleClasses")
            appendLine("\n--- AndroidManifest.xml ---")
            appendLine(manifestXml.take(12_000))
            if (activeXmlPath != "AndroidManifest.xml" && activeXmlContent.isNotBlank()) {
                appendLine("\n--- Active XML ($activeXmlPath) ---")
                appendLine(activeXmlContent.take(5_000))
            }
            if (activeDexClass != null && activeSmaliSource.isNotBlank()) {
                appendLine("\n--- Active Smali (${activeDexClass.descriptor}) ---")
                appendLine(activeSmaliSource.take(3_500))
            }
        }
    }

    private fun buildEditPrompt(
        userRequest: String,
        workspace: ApkProjectWorkspace,
        manifestXml: String,
        activeXmlPath: String,
        activeXmlContent: String,
        activeSmaliKey: String?,
        activeSmaliSource: String
    ): String {
        val xmlFiles = workspace.entries
            .filter { it.isXmlLike }
            .take(30)
            .joinToString(", ") { it.path }

        return buildString {
            appendLine("USER MODIFICATION REQUEST:")
            appendLine(userRequest)
            appendLine()
            appendLine("WORKSPACE SUMMARY:")
            appendLine("App: ${workspace.name}, Package: ${workspace.manifestSummary.packageName}")
            appendLine("Current Version: ${workspace.manifestSummary.versionName} (${workspace.manifestSummary.versionCode})")
            appendLine("SDK: min=${workspace.manifestSummary.minSdk}, target=${workspace.manifestSummary.targetSdk}")
            appendLine("Editable XML entries sample: $xmlFiles")
            appendLine()
            appendLine("--- CURRENT TARGET 1: AndroidManifest.xml ---")
            appendLine(manifestXml.take(12_000))
            if (activeXmlPath != "AndroidManifest.xml" && activeXmlContent.isNotBlank()) {
                appendLine()
                appendLine("--- CURRENT TARGET 2: $activeXmlPath ---")
                appendLine(activeXmlContent.take(6_000))
            }
            if (!activeSmaliKey.isNullOrBlank() && activeSmaliSource.isNotBlank()) {
                appendLine()
                appendLine("--- CURRENT TARGET 3 (SMALI): $activeSmaliKey ---")
                appendLine(activeSmaliSource.take(5_000))
            }
        }
    }

    private fun parseSeverity(raw: String): FlawSeverity = when (raw.uppercase()) {
        "CRITICAL" -> FlawSeverity.CRITICAL
        "HIGH" -> FlawSeverity.HIGH
        "LOW" -> FlawSeverity.LOW
        else -> FlawSeverity.MEDIUM
    }

    private fun parseCategory(raw: String): FlawCategory = when (raw.uppercase()) {
        "SECURITY" -> FlawCategory.SECURITY
        "MANIFEST" -> FlawCategory.MANIFEST
        "COMPATIBILITY" -> FlawCategory.COMPATIBILITY
        "PERFORMANCE" -> FlawCategory.PERFORMANCE
        "PLAY_POLICY" -> FlawCategory.PLAY_POLICY
        "CODE_SMALI" -> FlawCategory.CODE_SMALI
        else -> FlawCategory.MANIFEST
    }

    private fun parseImpact(raw: String): SuggestionImpact = when (raw.uppercase()) {
        "HIGH" -> SuggestionImpact.HIGH
        "LOW" -> SuggestionImpact.LOW
        else -> SuggestionImpact.MEDIUM
    }
}
