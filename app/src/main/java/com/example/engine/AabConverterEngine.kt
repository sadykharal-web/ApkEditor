package com.example.engine

import android.content.Context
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
                            modifiedText != null -> modifiedText.toByteArray(StandardCharsets.UTF_8)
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
