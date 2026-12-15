package com.example.engine

import android.content.Context
import com.example.model.ApkProjectWorkspace
import com.example.model.KeystoreProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Manages RSA-2048 PKCS12 Keystore profiles and performs APK rebuilding + alignment +
 * JAR v1 & APK Signature Scheme v2 SHA-256 signing.
 */
class ApkSignerEngine(private val context: Context) {

    private val keystoresDir: File
        get() = File(context.filesDir, "keystores").apply { mkdirs() }

    private val exportsDir: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    suspend fun ensureBuiltInDebugKeystore(): KeystoreProfile = withContext(Dispatchers.IO) {
        val debugFile = File(keystoresDir, "raizan_debug.p12")
        val alias = "raizan_debug"
        val pass = "raizan2026"
        val needsRegen = if (!debugFile.exists()) {
            true
        } else {
            runCatching {
                val ks = KeyStore.getInstance("PKCS12")
                FileInputStream(debugFile).use { ks.load(it, pass.toCharArray()) }
                val cert = ks.getCertificate(alias) as? X509Certificate
                cert == null || cert.notAfter.before(Date(System.currentTimeMillis() + 86_400_000L))
            }.getOrDefault(true)
        }
        if (needsRegen) {
            generatePkcs12Keystore(
                targetFile = debugFile,
                alias = alias,
                commonName = "Raizan APK Studio Debug",
                organization = "Raizan Workbench",
                country = "US",
                validityYears = 25,
                password = pass
            )
        }
        KeystoreProfile(
            id = "builtin_debug",
            alias = alias,
            commonName = "Raizan APK Studio Debug",
            organization = "Raizan Workbench",
            country = "US",
            validityYears = 25,
            keystoreFilePath = debugFile.absolutePath,
            storePassword = pass,
            keyPassword = pass,
            isBuiltInDebug = true
        )
    }

    suspend fun createCustomKeystore(
        alias: String,
        commonName: String,
        organization: String,
        country: String,
        validityYears: Int,
        password: String
    ): KeystoreProfile = withContext(Dispatchers.IO) {
        val safeAlias = alias.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "release_key" }
        val id = UUID.randomUUID().toString().take(8)
        val file = File(keystoresDir, "${safeAlias}_$id.p12")
        generatePkcs12Keystore(
            targetFile = file,
            alias = safeAlias,
            commonName = commonName,
            organization = organization,
            country = country,
            validityYears = validityYears.coerceIn(1, 50),
            password = password
        )
        KeystoreProfile(
            id = id,
            alias = safeAlias,
            commonName = commonName,
            organization = organization,
            country = country,
            validityYears = validityYears.coerceIn(1, 50),
            keystoreFilePath = file.absolutePath,
            storePassword = password,
            keyPassword = password,
            isBuiltInDebug = false
        )
    }

    suspend fun rebuildAndSignApk(
        workspace: ApkProjectWorkspace,
        profile: KeystoreProfile,
        onProgress: (String, Float) -> Unit
    ): Pair<File, List<String>> = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        fun log(msg: String, p: Float) {
            logs.add(msg)
            onProgress(msg, p)
        }

        log("Loading PKCS#12 keystore '${profile.alias}'...", 0.1f)
        val (cert, privateKey) = loadKeyAndCert(profile)

        val baseName = workspace.name.removeSuffix(".apk")
        val outApk = File(exportsDir, "${baseName}_signed.apk")
        val sourceFile = File(workspace.sourcePath)
        require(sourceFile.exists()) { "Source APK not found in workspace." }

        val manifestEntries = linkedMapOf<String, String>() // path -> SHA-256 base64

        log("Packaging aligned APK entries & compiling binary XML patches...", 0.3f)
        val writer = AlignedApkWriter(outApk)

        ZipFile(sourceFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val ze = entries.nextElement()
                val name = ze.name
                if (ze.isDirectory || isSignatureFile(name)) continue

                val modifiedBinary = workspace.modifiedBinaryFiles[name]
                val modifiedText = workspace.modifiedTextFiles[name]
                val bytes = when {
                    modifiedBinary != null -> {
                        log("Applying patched native binary: $name", 0.45f)
                        modifiedBinary
                    }
                    modifiedText != null -> {
                        if (name.endsWith(".xml", ignoreCase = true)) {
                            log("Compiling Binary AXML patch: $name", 0.45f)
                            val originalBytes = zip.getInputStream(ze).use { it.readBytes() }
                            BinaryXmlEncoder.encode(modifiedText, originalBytes)
                        } else {
                            log("Applying modified text patch: $name", 0.45f)
                            modifiedText.toByteArray(StandardCharsets.UTF_8)
                        }
                    }
                    else -> zip.getInputStream(ze).use { it.readBytes() }
                }

                val isArsc = name == "resources.arsc"
                val isStoredSo = name.endsWith(".so", ignoreCase = true) && ze.method == ZipEntry.STORED
                val forceStored = isArsc || ze.method == ZipEntry.STORED
                val alignment = when {
                    isStoredSo -> 16384
                    isArsc || forceStored -> 4
                    else -> 1
                }

                writer.writeEntry(name, bytes, forceStored = forceStored, alignment = alignment)
                manifestEntries[name] = Asn1DerBuilder.sha256Base64(bytes)
            }
        }

        // Include modified Smali patches as workspace metadata bundle if present
        workspace.modifiedSmaliMethods.forEach { (methodKey, smaliBody) ->
            val patchPath = "assets/raizan_smali_patches/${methodKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.smali"
            val patchBytes = smaliBody.toByteArray(StandardCharsets.UTF_8)
            writer.writeEntry(patchPath, patchBytes, forceStored = false, alignment = 1)
            manifestEntries[patchPath] = Asn1DerBuilder.sha256Base64(patchBytes)
            log("Embedded Smali patch artifact: $patchPath", 0.58f)
        }

        log("Computing SHA-256 digests for ${manifestEntries.size} archive entries...", 0.70f)
        val manifestSb = StringBuilder()
        manifestSb.append("Manifest-Version: 1.0\r\n")
        manifestSb.append("Created-By: Raizan Apk Editor (SHA-256 Signer)\r\n\r\n")
        for ((name, digest) in manifestEntries) {
            manifestSb.append("Name: ").append(name).append("\r\n")
            manifestSb.append("SHA-256-Digest: ").append(digest).append("\r\n\r\n")
        }
        val manifestBytes = manifestSb.toString().toByteArray(StandardCharsets.UTF_8)
        writer.writeEntry("META-INF/MANIFEST.MF", manifestBytes, forceStored = false, alignment = 1)

        log("Generating META-INF/CERT.SF & v1 RSA-2048 signature...", 0.80f)
        val manifestDigest = Asn1DerBuilder.sha256Base64(manifestBytes)
        val sfSb = StringBuilder()
        sfSb.append("Signature-Version: 1.0\r\n")
        sfSb.append("Created-By: Raizan Apk Editor\r\n")
        sfSb.append("X-Android-APK-Signed: 2\r\n")
        sfSb.append("SHA-256-Digest-Manifest: ").append(manifestDigest).append("\r\n\r\n")
        for ((name, _) in manifestEntries) {
            val entryHeader = "Name: $name\r\nSHA-256-Digest: ${manifestEntries[name]}\r\n\r\n"
            val sectionDigest = Asn1DerBuilder.sha256Base64(entryHeader.toByteArray(StandardCharsets.UTF_8))
            sfSb.append("Name: ").append(name).append("\r\n")
            sfSb.append("SHA-256-Digest: ").append(sectionDigest).append("\r\n\r\n")
        }
        val sfBytes = sfSb.toString().toByteArray(StandardCharsets.UTF_8)
        writer.writeEntry("META-INF/CERT.SF", sfBytes, forceStored = false, alignment = 1)

        val pkcs7Bytes = Asn1DerBuilder.buildPkcs7SignedData(cert, privateKey, sfBytes)
        writer.writeEntry("META-INF/CERT.RSA", pkcs7Bytes, forceStored = false, alignment = 1)

        log("Writing APK Signature Scheme v2 block (APK Sig Block 42)...", 0.92f)
        writer.finish(cert, privateKey)

        log("Signed v1+v2 APK written (${outApk.length() / 1024} KB): ${outApk.name}", 1.0f)
        outApk to logs
    }

    private fun generatePkcs12Keystore(
        targetFile: File,
        alias: String,
        commonName: String,
        organization: String,
        country: String,
        validityYears: Int,
        password: String
    ) {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        val certBytes = Asn1DerBuilder.createSelfSignedX509(
            keyPair = kp,
            commonName = commonName,
            organization = organization,
            country = country,
            validityYears = validityYears
        )
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate

        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        val passChars = password.toCharArray()
        ks.setKeyEntry(alias, kp.private, passChars, arrayOf(cert))
        FileOutputStream(targetFile).use { fos ->
            ks.store(fos, passChars)
        }
    }

    private fun loadKeyAndCert(profile: KeystoreProfile): Pair<X509Certificate, PrivateKey> {
        val ksFile = File(profile.keystoreFilePath)
        val ks = KeyStore.getInstance("PKCS12")
        FileInputStream(ksFile).use { fis ->
            ks.load(fis, profile.storePassword.toCharArray())
        }
        val key = ks.getKey(profile.alias, profile.keyPassword.toCharArray()) as PrivateKey
        val cert = ks.getCertificate(profile.alias) as X509Certificate
        return cert to key
    }

    private fun isSignatureFile(path: String): Boolean {
        if (!path.startsWith("META-INF/")) return false
        val upper = path.uppercase()
        return upper == "META-INF/MANIFEST.MF" ||
            upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC")
    }
}
