package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.AabInspectionInfo
import com.example.model.ApkProjectWorkspace
import com.example.model.KeystoreProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Converts an APK into an Android App Bundle (.aab) container with:
 * - BundleConfig.pb (protobuf bundletool descriptor)
 * - base/manifest/AndroidManifest.xml
 * - base/dex/classes*.dex
 * - base/res/...
 * - base/lib/... + base/native.pb
 * - base/assets/... + base/assets.pb
 * - base/resources.pb
 * - Optional JAR signature (META-INF/CERT.RSA)
 */
class AabConverterEngine(private val context: Context) {

    private val exportsDir: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    suspend fun convertApkToAab(
        workspace: ApkProjectWorkspace,
        signBundle: Boolean,
        signingProfile: KeystoreProfile?,
        onProgress: (String, Float) -> Unit
    ): Pair<File, List<String>> = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        fun log(msg: String, p: Float) {
            logs.add(msg)
            onProgress(msg, p)
        }

        val sourceApk = File(workspace.sourcePath)
        require(sourceApk.exists()) { "Source APK file not found." }

        val baseName = workspace.name.removeSuffix(".apk")
        val outAab = File(exportsDir, "${baseName}.aab")
        val manifestDigests = linkedMapOf<String, String>()

        var dexCount = 0
        var resCount = 0
        var nativeAbis = linkedSetOf<String>()
        var assetCount = 0

        log("Initializing Android App Bundle container...", 0.1f)
        ZipOutputStream(FileOutputStream(outAab)).use { zos ->
            // 1. Write BundleConfig.pb
            log("Writing BundleConfig.pb (bundletool 1.16.0 schema)...", 0.2f)
            val bundleConfigBytes = buildBundleConfigProto()
            writeEntry(zos, "BundleConfig.pb", bundleConfigBytes, manifestDigests)

            // 2. Transform APK entries into base/ module paths
            ZipFile(sourceApk).use { zip ->
                val enumEntries = zip.entries()
                while (enumEntries.hasMoreElements()) {
                    val ze = enumEntries.nextElement()
                    if (ze.isDirectory) continue
                    val name = ze.name
                    if (name.startsWith("META-INF/")) continue

                    val mappedPath: String? = when {
                        name == "AndroidManifest.xml" -> "base/manifest/AndroidManifest.xml"
                        name.endsWith(".dex") && !name.contains('/') -> {
                            dexCount++
                            "base/dex/$name"
                        }
                        name == "resources.arsc" -> "base/resources.pb"
                        name.startsWith("res/") -> {
                            resCount++
                            "base/$name"
                        }
                        name.startsWith("lib/") -> {
                            val abi = name.removePrefix("lib/").substringBefore('/')
                            if (abi.isNotEmpty()) nativeAbis.add(abi)
                            "base/$name"
                        }
                        name.startsWith("assets/") -> {
                            assetCount++
                            "base/$name"
                        }
                        else -> "base/root/$name"
                    }

                    if (mappedPath != null) {
                        val modifiedBinary = workspace.modifiedBinaryFiles[name]
                        val modifiedText = workspace.modifiedTextFiles[name]
                        val bytes = when {
                            modifiedBinary != null -> modifiedBinary
                            modifiedText != null -> {
                                if (name.endsWith(".xml", ignoreCase = true)) {
                                    val originalBytes = zip.getInputStream(ze).use { it.readBytes() }
                                    BinaryXmlEncoder.encode(modifiedText, originalBytes)
                                } else {
                                    modifiedText.toByteArray(StandardCharsets.UTF_8)
                                }
                            }
                            else -> zip.getInputStream(ze).use { it.readBytes() }
                        }
                        writeEntry(zos, mappedPath, bytes, manifestDigests)
                    }
                }
            }

            log("Mapped $dexCount DEX, $resCount resources, $assetCount assets into base/ module.", 0.65f)

            // 3. Emit native.pb & assets.pb module descriptors if applicable
            if (nativeAbis.isNotEmpty()) {
                log("Generating base/native.pb for ABIs: ${nativeAbis.joinToString()}...", 0.75f)
                val nativePb = buildNativeLibrariesProto(nativeAbis.toList())
                writeEntry(zos, "base/native.pb", nativePb, manifestDigests)
            }
            if (assetCount > 0) {
                log("Generating base/assets.pb asset directory descriptor...", 0.82f)
                val assetsPb = buildSimpleProtoString(1, "assets")
                writeEntry(zos, "base/assets.pb", assetsPb, manifestDigests)
            }

            // 4. Sign AAB if requested
            if (signBundle && signingProfile != null) {
                log("Signing AAB archive with '${signingProfile.alias}'...", 0.90f)
                val ks = KeyStore.getInstance("PKCS12")
                FileInputStream(signingProfile.keystoreFilePath).use { fis ->
                    ks.load(fis, signingProfile.storePassword.toCharArray())
                }
                val key = ks.getKey(signingProfile.alias, signingProfile.keyPassword.toCharArray()) as PrivateKey
                val cert = ks.getCertificate(signingProfile.alias) as X509Certificate

                val mfSb = StringBuilder("Manifest-Version: 1.0\r\nCreated-By: Raizan Apk Editor AAB Converter\r\n\r\n")
                manifestDigests.forEach { (p, d) ->
                    mfSb.append("Name: $p\r\nSHA-256-Digest: $d\r\n\r\n")
                }
                val mfBytes = mfSb.toString().toByteArray(StandardCharsets.UTF_8)
                zos.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
                zos.write(mfBytes)
                zos.closeEntry()

                val sfSb = StringBuilder("Signature-Version: 1.0\r\nSHA-256-Digest-Manifest: ${Asn1DerBuilder.sha256Base64(mfBytes)}\r\n\r\n")
                manifestDigests.forEach { (p, d) ->
                    val section = "Name: $p\r\nSHA-256-Digest: $d\r\n\r\n"
                    sfSb.append("Name: $p\r\nSHA-256-Digest: ${Asn1DerBuilder.sha256Base64(section.toByteArray(StandardCharsets.UTF_8))}\r\n\r\n")
                }
                val sfBytes = sfSb.toString().toByteArray(StandardCharsets.UTF_8)
                zos.putNextEntry(ZipEntry("META-INF/CERT.SF"))
                zos.write(sfBytes)
                zos.closeEntry()

                val pkcs7 = Asn1DerBuilder.buildPkcs7SignedData(cert, key, sfBytes)
                zos.putNextEntry(ZipEntry("META-INF/CERT.RSA"))
                zos.write(pkcs7)
                zos.closeEntry()
            }
        }

        log("App Bundle (.aab) generated (${outAab.length() / 1024} KB): ${outAab.name}", 1.0f)
        outAab to logs
    }

    private val aabCacheDir: File
        get() = File(context.filesDir, "aab_cache").apply { mkdirs() }

    suspend fun inspectAabFromUri(uri: Uri): AabInspectionInfo = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: "bundle.aab"
        val id = UUID.randomUUID().toString().take(8)
        val cachedFile = File(aabCacheDir, "${id}_source.aab")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(cachedFile).use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to open selected .aab file.")
        inspectAabFile(cachedFile, displayName)
    }

    suspend fun inspectAabFile(aabFile: File, displayName: String = aabFile.name): AabInspectionInfo =
        withContext(Dispatchers.IO) {
            require(aabFile.exists() && aabFile.length() > 0) { "AAB file is empty or missing." }

            val modules = linkedSetOf<String>()
            val nativeAbis = linkedSetOf<String>()
            var dexCount = 0
            var resCount = 0
            var assetCount = 0
            var hasBundleConfig = false
            var hasManifest = false
            var hasResourcesPb = false

            ZipFile(aabFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val ze = entries.nextElement()
                    if (ze.isDirectory) continue
                    val path = ze.name
                    if (path == "BundleConfig.pb") {
                        hasBundleConfig = true
                        continue
                    }
                    if (path.startsWith("META-INF/") || path.startsWith("BUNDLE-METADATA/")) continue

                    val moduleName = path.substringBefore('/', "")
                    if (moduleName.isNotEmpty() && path.contains('/')) {
                        modules.add(moduleName)
                    }

                    val relPath = path.substringAfter('/', "")
                    when {
                        relPath == "manifest/AndroidManifest.xml" -> hasManifest = true
                        relPath.startsWith("dex/") && relPath.endsWith(".dex") -> dexCount++
                        relPath.startsWith("res/") -> resCount++
                        relPath.startsWith("assets/") -> assetCount++
                        relPath == "resources.pb" || relPath == "resources.arsc" -> hasResourcesPb = true
                        relPath.startsWith("lib/") -> {
                            val abi = relPath.removePrefix("lib/").substringBefore('/')
                            if (abi.isNotEmpty()) nativeAbis.add(abi)
                        }
                    }
                }
            }

            AabInspectionInfo(
                fileName = displayName,
                cachedPath = aabFile.absolutePath,
                fileSizeBytes = aabFile.length(),
                modules = modules.toList(),
                dexCount = dexCount,
                resCount = resCount,
                nativeAbis = nativeAbis.toList().sorted(),
                assetCount = assetCount,
                hasBundleConfig = hasBundleConfig,
                hasManifest = hasManifest,
                hasResourcesPb = hasResourcesPb
            )
        }

    suspend fun convertAabToApk(
        aabInfo: AabInspectionInfo,
        selectedAbiFilter: String?,
        signApk: Boolean,
        signingProfile: KeystoreProfile?,
        onProgress: (String, Float) -> Unit
    ): Pair<File, List<String>> = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        fun log(msg: String, p: Float) {
            logs.add(msg)
            onProgress(msg, p)
        }

        val sourceAab = File(aabInfo.cachedPath)
        require(sourceAab.exists()) { "Cached AAB file not found." }

        val baseName = aabInfo.fileName.removeSuffix(".aab").removeSuffix(".AAB")
        val suffix = if (selectedAbiFilter.isNullOrBlank()) "universal" else selectedAbiFilter
        val outApk = File(exportsDir, "${baseName}_${suffix}.apk")
        val manifestDigests = linkedMapOf<String, String>()
        val writtenPaths = HashSet<String>()

        var nextDexIndex = 1
        var copiedDex = 0
        var copiedRes = 0
        var copiedNative = 0
        var copiedAssets = 0

        log("Extracting App Bundle modules (${aabInfo.modules.joinToString().ifEmpty { "base" }})...", 0.12f)
        val writer = AlignedApkWriter(outApk)

        ZipFile(sourceAab).use { zip ->
            val allEntries = zip.entries().toList().sortedWith(
                compareBy<ZipEntry> { !it.name.startsWith("base/") }.thenBy { it.name }
            )

            for (ze in allEntries) {
                if (ze.isDirectory) continue
                val path = ze.name
                if (path == "BundleConfig.pb" ||
                    path.startsWith("META-INF/") ||
                    path.startsWith("BUNDLE-METADATA/")
                ) {
                    continue
                }

                val module = path.substringBefore('/', "")
                val relPath = path.substringAfter('/', "")
                if (relPath.isEmpty()) continue

                val mappedApkPath: String? = when {
                    relPath == "manifest/AndroidManifest.xml" && module == "base" -> "AndroidManifest.xml"
                    relPath == "manifest/AndroidManifest.xml" -> null
                    relPath.startsWith("dex/") && relPath.endsWith(".dex") -> {
                        copiedDex++
                        val dexName = if (nextDexIndex == 1) "classes.dex" else "classes${nextDexIndex}.dex"
                        nextDexIndex++
                        dexName
                    }
                    relPath == "resources.pb" && module == "base" -> "resources.arsc"
                    relPath == "resources.arsc" && module == "base" -> "resources.arsc"
                    relPath.startsWith("res/") -> {
                        copiedRes++
                        relPath
                    }
                    relPath.startsWith("lib/") -> {
                        val abi = relPath.removePrefix("lib/").substringBefore('/')
                        if (selectedAbiFilter.isNullOrBlank() || abi == selectedAbiFilter) {
                            copiedNative++
                            relPath
                        } else {
                            null
                        }
                    }
                    relPath.startsWith("assets/") -> {
                        copiedAssets++
                        relPath
                    }
                    relPath.startsWith("root/") -> relPath.removePrefix("root/")
                    relPath.endsWith(".pb") -> null
                    else -> relPath
                }

                if (mappedApkPath != null && writtenPaths.add(mappedApkPath)) {
                    val bytes = zip.getInputStream(ze).use { it.readBytes() }
                    val isArsc = mappedApkPath == "resources.arsc"
                    val isStoredSo = mappedApkPath.endsWith(".so", ignoreCase = true) && ze.method == ZipEntry.STORED
                    val forceStored = isArsc || ze.method == ZipEntry.STORED
                    val alignment = when {
                        isStoredSo -> 16384
                        isArsc || forceStored -> 4
                        else -> 1
                    }
                    writer.writeEntry(mappedApkPath, bytes, forceStored = forceStored, alignment = alignment)
                    manifestDigests[mappedApkPath] = Asn1DerBuilder.sha256Base64(bytes)
                }
            }
        }

        log("Packaged $copiedDex DEX, $copiedRes res, $copiedNative native libs, $copiedAssets assets.", 0.65f)
        if (aabInfo.hasResourcesPb) {
            log("Mapped base/resources.pb -> resources.arsc (uncompressed & 4-byte aligned).", 0.72f)
        }

        if (signApk && signingProfile != null) {
            log("Signing universal APK with '${signingProfile.alias}' (v1 + v2 SHA256withRSA)...", 0.85f)
            val ks = KeyStore.getInstance("PKCS12")
            FileInputStream(signingProfile.keystoreFilePath).use { fis ->
                ks.load(fis, signingProfile.storePassword.toCharArray())
            }
            val key = ks.getKey(signingProfile.alias, signingProfile.keyPassword.toCharArray()) as PrivateKey
            val cert = ks.getCertificate(signingProfile.alias) as X509Certificate

            val mfSb = StringBuilder("Manifest-Version: 1.0\r\nCreated-By: Raizan Apk Editor (AAB2APK)\r\n\r\n")
            manifestDigests.forEach { (p, d) ->
                mfSb.append("Name: $p\r\nSHA-256-Digest: $d\r\n\r\n")
            }
            val mfBytes = mfSb.toString().toByteArray(StandardCharsets.UTF_8)
            writer.writeEntry("META-INF/MANIFEST.MF", mfBytes, forceStored = false, alignment = 1)

            val sfSb = StringBuilder(
                "Signature-Version: 1.0\r\nX-Android-APK-Signed: 2\r\nSHA-256-Digest-Manifest: ${Asn1DerBuilder.sha256Base64(mfBytes)}\r\n\r\n"
            )
            manifestDigests.forEach { (p, d) ->
                val section = "Name: $p\r\nSHA-256-Digest: $d\r\n\r\n"
                sfSb.append("Name: $p\r\nSHA-256-Digest: ${Asn1DerBuilder.sha256Base64(section.toByteArray(StandardCharsets.UTF_8))}\r\n\r\n")
            }
            val sfBytes = sfSb.toString().toByteArray(StandardCharsets.UTF_8)
            writer.writeEntry("META-INF/CERT.SF", sfBytes, forceStored = false, alignment = 1)

            val pkcs7 = Asn1DerBuilder.buildPkcs7SignedData(cert, key, sfBytes)
            writer.writeEntry("META-INF/CERT.RSA", pkcs7, forceStored = false, alignment = 1)
            writer.finish(cert, key)
        } else {
            writer.finish(null, null)
        }

        log("Converted APK ready (${outApk.length() / 1024} KB): ${outApk.name}", 1.0f)
        outApk to logs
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

    private fun writeEntry(
        zos: ZipOutputStream,
        path: String,
        bytes: ByteArray,
        digests: MutableMap<String, String>
    ) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(bytes)
        zos.closeEntry()
        digests[path] = Asn1DerBuilder.sha256Base64(bytes)
    }

    private fun buildBundleConfigProto(): ByteArray {
        // Minimal valid BundleConfig protobuf:
        // field 1 (Bundletool): { field 1 (version): "1.16.0" }
        // field 3 (Compression): { field 1 (uncompressed_glob): "assets/**" }
        val out = ByteArrayOutputStream()
        val versionBytes = buildSimpleProtoString(1, "1.16.0")
        writeProtoFieldBytes(out, 1, versionBytes)
        val globBytes = buildSimpleProtoString(1, "assets/**")
        writeProtoFieldBytes(out, 3, globBytes)
        return out.toByteArray()
    }

    private fun buildNativeLibrariesProto(abis: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        for (abi in abis) {
            val dirEntry = buildSimpleProtoString(1, "lib/$abi")
            writeProtoFieldBytes(out, 1, dirEntry)
        }
        return out.toByteArray()
    }

    private fun buildSimpleProtoString(fieldNumber: Int, value: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeProtoFieldBytes(out, fieldNumber, value.toByteArray(StandardCharsets.UTF_8))
        return out.toByteArray()
    }

    private fun writeProtoFieldBytes(out: ByteArrayOutputStream, fieldNumber: Int, payload: ByteArray) {
        val tag = (fieldNumber shl 3) or 2 // wire type 2 (length-delimited)
        writeVarint(out, tag)
        writeVarint(out, payload.size)
        out.write(payload)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }
}
