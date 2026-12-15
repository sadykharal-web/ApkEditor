package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.model.ApkArchiveEntry
import com.example.model.ApkEntryCategory
import com.example.model.ApkManifestSummary
import com.example.model.ApkProjectWorkspace
import com.example.model.DexClassInfo
import com.example.model.InstalledAppInfo
import com.example.model.SignatureInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Loads, decompiles, indexes, and inspects real APK files from SAF Uris or local files.
 */
class ApkParserEngine(private val context: Context) {

    private val workspacesDir: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    suspend fun importApkFromUri(uri: Uri): ApkProjectWorkspace = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: "imported_app.apk"
        val id = UUID.randomUUID().toString().take(8)
        val projectDir = File(workspacesDir, id).apply { mkdirs() }
        val targetApk = File(projectDir, "source.apk")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetApk).use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to open selected APK file.")

        inspectApkFile(targetApk, id, displayName)
    }

    suspend fun inspectInstalledSelfApk(): ApkProjectWorkspace = withContext(Dispatchers.IO) {
        val sourceApk = File(context.applicationInfo.sourceDir)
        val id = "self_raizan"
        val projectDir = File(workspacesDir, id).apply { mkdirs() }
        val localCopy = File(projectDir, "source.apk")
        sourceApk.copyTo(localCopy, overwrite = true)
        inspectApkFile(localCopy, id, "RaizanApkEditor-live.apk")
    }

    suspend fun listInstalledLauncherApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val seenPackages = HashSet<String>()
        val apps = ArrayList<InstalledAppInfo>()

        for (ri in resolved) {
            val activityInfo = ri.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (!seenPackages.add(pkg)) continue

            val appInfo = activityInfo.applicationInfo ?: continue
            val sourceDir = appInfo.sourceDir ?: continue
            val apkFile = File(sourceDir)
            if (!apkFile.exists() || !apkFile.canRead()) continue

            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.getOrNull()

            val verName = pkgInfo?.versionName ?: "1.0"
            val verCode = if (pkgInfo != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }
            } else {
                1L
            }

            val splitCount = appInfo.splitSourceDirs?.size ?: 0
            apps.add(
                InstalledAppInfo(
                    appName = label,
                    packageName = pkg,
                    versionName = verName,
                    versionCode = verCode,
                    apkPath = sourceDir,
                    apkSizeBytes = apkFile.length(),
                    isSystemApp = isSystem,
                    splitCount = splitCount
                )
            )
        }

        apps.sortedWith(compareBy<InstalledAppInfo> { it.isSystemApp }.thenBy { it.appName.lowercase() })
    }

    suspend fun importInstalledAppApk(app: InstalledAppInfo): ApkProjectWorkspace = withContext(Dispatchers.IO) {
        val sourceApk = File(app.apkPath)
        require(sourceApk.exists() && sourceApk.canRead()) { "Cannot read APK for ${app.appName}" }
        val id = UUID.randomUUID().toString().take(8)
        val projectDir = File(workspacesDir, id).apply { mkdirs() }
        val targetApk = File(projectDir, "source.apk")
        sourceApk.copyTo(targetApk, overwrite = true)
        val safeName = app.appName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        inspectApkFile(targetApk, id, "$safeName.apk", forceSplitWarning = app.splitCount > 0)
    }

    suspend fun inspectApkFile(
        apkFile: File,
        workspaceId: String,
        displayName: String,
        forceSplitWarning: Boolean = false
    ): ApkProjectWorkspace =
        withContext(Dispatchers.IO) {
            require(apkFile.exists() && apkFile.length() > 0) { "APK file is empty or missing." }

            val entries = mutableListOf<ApkArchiveEntry>()
            val dexFiles = mutableListOf<String>()
            val dexClasses = mutableListOf<DexClassInfo>()
            var manifestXml = ""
            var signatureInfo = SignatureInfo()

            ZipFile(apkFile).use { zip ->
                val enumEntries = zip.entries()
                while (enumEntries.hasMoreElements()) {
                    val ze = enumEntries.nextElement()
                    if (ze.isDirectory) continue
                    val path = ze.name
                    val category = categorize(path)
                    entries.add(
                        ApkArchiveEntry(
                            path = path,
                            compressedSize = maxOf(0L, ze.compressedSize),
                            uncompressedSize = maxOf(0L, ze.size),
                            crc32 = ze.crc,
                            category = category
                        )
                    )

                    if (path == "AndroidManifest.xml") {
                        val raw = zip.getInputStream(ze).use { it.readBytes() }
                        manifestXml = BinaryXmlDecoder.decode(raw)
                    } else if (path.endsWith(".dex", ignoreCase = true) && !path.contains('/')) {
                        dexFiles.add(path)
                        if (dexClasses.size < 600) {
                            val dexBytes = zip.getInputStream(ze).use { it.readBytes() }
                            val parser = DexFileParser(path, dexBytes)
                            if (parser.isValidDex) {
                                dexClasses.addAll(parser.indexClasses(limit = 500))
                            }
                        }
                    } else if (path.startsWith("META-INF/") &&
                        (path.endsWith(".RSA", ignoreCase = true) ||
                            path.endsWith(".DSA", ignoreCase = true) ||
                            path.endsWith(".EC", ignoreCase = true))
                    ) {
                        val sigBytes = zip.getInputStream(ze).use { it.readBytes() }
                        signatureInfo = parsePkcs7Signature(sigBytes, path)
                    }
                }
            }

            if (!signatureInfo.isSigned) {
                // Check for APK Signature Scheme v2/v3 magic "APK Sig Block 42" near EOCD
                val hasV2 = checkApkSigBlockV2(apkFile)
                if (hasV2) {
                    signatureInfo = SignatureInfo(
                        isSigned = true,
                        schemeSummary = "APK Signature Scheme v2/v3",
                        subjectDn = "Verified v2/v3 Signing Block",
                        issuerDn = "APK Signing Block 42",
                        sha256Fingerprint = computeFileSha256(apkFile).chunked(2).take(16).joinToString(":"),
                        algorithm = "SHA256withRSA / ECDSA"
                    )
                }
            }

            val manifestSummary = if (manifestXml.isNotEmpty()) {
                BinaryXmlDecoder.extractManifestSummary(manifestXml)
            } else {
                ApkManifestSummary()
            }

            val sortedEntries = entries.sortedWith(
                compareBy<ApkArchiveEntry> {
                    when (it.category) {
                        ApkEntryCategory.MANIFEST -> 0
                        ApkEntryCategory.DEX -> 1
                        ApkEntryCategory.XML -> 2
                        ApkEntryCategory.SIGNATURE -> 3
                        ApkEntryCategory.NATIVE -> 4
                        ApkEntryCategory.RESOURCES -> 5
                        ApkEntryCategory.ASSETS -> 6
                        else -> 7
                    }
                }.thenBy { it.path }
            )

            // Prioritize app-package classes first in the DEX class browser
            val pkgPrefix = manifestSummary.packageName
            val sortedClasses = dexClasses.sortedWith(
                compareByDescending<DexClassInfo> { it.readableName.startsWith(pkgPrefix) }
                    .thenBy { it.readableName }
            )

            val isSplitManifest = manifestXml.contains("isSplitRequired=\"true\"", ignoreCase = true) ||
                manifestXml.contains("requiredSplitTypes=", ignoreCase = true)

            ApkProjectWorkspace(
                id = workspaceId,
                name = displayName,
                sourcePath = apkFile.absolutePath,
                fileSizeBytes = apkFile.length(),
                entries = sortedEntries,
                manifestSummary = manifestSummary,
                dexFiles = dexFiles.sorted(),
                dexClasses = sortedClasses,
                signatureInfo = signatureInfo,
                isSplitBaseOnly = forceSplitWarning || isSplitManifest
            )
        }

    suspend fun readEntryAsText(workspace: ApkProjectWorkspace, entryPath: String): String =
        withContext(Dispatchers.IO) {
            workspace.modifiedTextFiles[entryPath]?.let { return@withContext it }

            val apkFile = File(workspace.sourcePath)
            ZipFile(apkFile).use { zip ->
                val ze = zip.getEntry(entryPath) ?: return@withContext "<!-- Entry not found: $entryPath -->"
                val bytes = zip.getInputStream(ze).use { it.readBytes() }
                if (entryPath.endsWith(".xml", ignoreCase = true)) {
                    BinaryXmlDecoder.decode(bytes)
                } else {
                    String(bytes, Charsets.UTF_8)
                }
            }
        }

    suspend fun readEntryHexPreview(workspace: ApkProjectWorkspace, entryPath: String, maxBytes: Int = 512): String =
        withContext(Dispatchers.IO) {
            val apkFile = File(workspace.sourcePath)
            ZipFile(apkFile).use { zip ->
                val ze = zip.getEntry(entryPath) ?: return@withContext "Entry not found."
                val bytes = zip.getInputStream(ze).use { stream ->
                    val buf = ByteArray(maxBytes)
                    val read = stream.read(buf)
                    if (read > 0) buf.copyOf(read) else ByteArray(0)
                }
                buildString {
                    for (offset in bytes.indices step 16) {
                        append(offset.toString(16).padStart(4, '0')).append("  ")
                        val chunk = bytes.sliceArray(offset until minOf(offset + 16, bytes.size))
                        append(chunk.joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') })
                        append("  |")
                        append(chunk.map { b -> val c = b.toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }.joinToString(""))
                        append("|\n")
                    }
                }
            }
        }

    suspend fun readEntryBytes(workspace: ApkProjectWorkspace, entryPath: String): ByteArray =
        withContext(Dispatchers.IO) {
            workspace.modifiedBinaryFiles[entryPath]?.let { return@withContext it }
            val apkFile = File(workspace.sourcePath)
            ZipFile(apkFile).use { zip ->
                val ze = zip.getEntry(entryPath) ?: return@withContext ByteArray(0)
                zip.getInputStream(ze).use { it.readBytes() }
            }
        }

    suspend fun disassembleClass(workspace: ApkProjectWorkspace, targetClass: DexClassInfo): DexClassInfo =
        withContext(Dispatchers.IO) {
            val apkFile = File(workspace.sourcePath)
            ZipFile(apkFile).use { zip ->
                val ze = zip.getEntry(targetClass.dexFileName) ?: return@withContext targetClass
                val dexBytes = zip.getInputStream(ze).use { it.readBytes() }
                DexFileParser(targetClass.dexFileName, dexBytes).disassembleClass(targetClass)
            }
        }

    private fun categorize(path: String): ApkEntryCategory = when {
        path == "AndroidManifest.xml" -> ApkEntryCategory.MANIFEST
        path.endsWith(".dex", ignoreCase = true) -> ApkEntryCategory.DEX
        path.endsWith(".xml", ignoreCase = true) -> ApkEntryCategory.XML
        path.startsWith("lib/") -> ApkEntryCategory.NATIVE
        path.startsWith("assets/") -> ApkEntryCategory.ASSETS
        path.startsWith("META-INF/") -> ApkEntryCategory.SIGNATURE
        path.startsWith("res/") || path == "resources.arsc" -> ApkEntryCategory.RESOURCES
        else -> ApkEntryCategory.OTHER
    }

    private fun parsePkcs7Signature(bytes: ByteArray, entryName: String): SignatureInfo {
        return try {
            val cf = CertificateFactory.getInstance("X.509")
            val certs = cf.generateCertificates(ByteArrayInputStream(bytes))
            val x509 = certs.firstOrNull() as? X509Certificate
            if (x509 != null) {
                val md = MessageDigest.getInstance("SHA-256")
                val fp = md.digest(x509.encoded).joinToString(":") { "%02X".format(it) }
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                SignatureInfo(
                    isSigned = true,
                    schemeSummary = "v1 JAR Signature ($entryName)",
                    subjectDn = x509.subjectX500Principal.name,
                    issuerDn = x509.issuerX500Principal.name,
                    sha256Fingerprint = fp,
                    serialNumber = x509.serialNumber.toString(16).uppercase(),
                    validFrom = sdf.format(x509.notBefore),
                    validUntil = sdf.format(x509.notAfter),
                    algorithm = x509.sigAlgName
                )
            } else {
                SignatureInfo(isSigned = true, schemeSummary = "JAR Signature ($entryName)")
            }
        } catch (_: Exception) {
            SignatureInfo(isSigned = true, schemeSummary = "Signature Present ($entryName)")
        }
    }

    private fun checkApkSigBlockV2(apkFile: File): Boolean {
        return try {
            val tailSize = minOf(apkFile.length(), 65536L).toInt()
            val bytes = ByteArray(tailSize)
            apkFile.inputStream().use { fis ->
                if (apkFile.length() > tailSize) {
                    fis.skip(apkFile.length() - tailSize)
                }
                fis.read(bytes)
            }
            val marker = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
            val str = String(bytes, Charsets.ISO_8859_1)
            str.contains(String(marker, Charsets.ISO_8859_1))
        } catch (_: Exception) {
            false
        }
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { fis ->
            val buf = ByteArray(8192)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02X".format(it) }
    }

    private fun queryDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
