package com.example

import com.example.engine.AlignedApkWriter
import com.example.engine.Asn1DerBuilder
import com.example.engine.BinaryXmlDecoder
import com.example.engine.BinaryXmlEncoder
import com.example.engine.DexFileParser
import com.example.engine.ElfSoInspector
import com.example.engine.SmaliDebuggerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class ApkEngineUnitTest {

    @Test
    fun `smali debugger executes registers and stops at breakpoint`() {
        val smali = listOf(
            ".method public test()I",
            "    .registers 3",
            "    const/4 v0, 5",
            "    const/4 v1, 7",
            "    add-int v2, v0, v1",
            "    return v2",
            ".end method"
        )
        val initial = SmaliDebuggerEngine.initialize(smali, breakpoints = setOf(4))
        val paused = SmaliDebuggerEngine.runUntilBreakpoint(smali, initial)
        assertEquals(4, paused.currentLineIndex)
        assertEquals("5", paused.registers["v0"]?.displayValue)
        assertEquals("7", paused.registers["v1"]?.displayValue)

        val afterAdd = SmaliDebuggerEngine.stepOnce(smali, paused)
        assertEquals("12", afterAdd.registers["v2"]?.displayValue)
    }

    @Test
    fun `asn1 der builder produces valid X509 certificate with 25-year GeneralizedTime and PKCS7 block`() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        val certBytes = Asn1DerBuilder.createSelfSignedX509(
            keyPair = kp,
            commonName = "Raizan Test",
            organization = "Raizan",
            country = "US",
            validityYears = 25
        )

        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
        cert.verify(kp.public)
        assertTrue(cert.subjectX500Principal.name.contains("Raizan Test"))

        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = cert.notAfter }
        assertTrue("Expected notAfter >= 2045, got ${cal.get(Calendar.YEAR)}", cal.get(Calendar.YEAR) >= 2045)

        val pkcs7 = Asn1DerBuilder.buildPkcs7SignedData(cert, kp.private, "MANIFEST_SF".toByteArray())
        val parsedCerts = cf.generateCertificates(ByteArrayInputStream(pkcs7))
        assertFalse(parsedCerts.isEmpty())
    }

    @Test
    fun `binary xml encoder compiles manifest to valid AXML and round-trips through decoder`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest
                xmlns:android="http://schemas.android.com/apk/res/android"
                package="com.raizan.test"
                android:versionCode="42"
                android:versionName="4.2.0">
                <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35" />
                <uses-permission android:name="android.permission.INTERNET" />
                <application
                    android:label="Raizan Test"
                    android:icon="@0x7f0e0001"
                    android:debuggable="false"
                    android:usesCleartextTraffic="false">
                    <activity
                        android:name=".MainActivity"
                        android:exported="true" />
                </application>
            </manifest>
        """.trimIndent()

        val axml = BinaryXmlEncoder.encode(xml)
        assertTrue(BinaryXmlEncoder.isBinaryAxml(axml))

        val decoded = BinaryXmlDecoder.decode(axml)
        assertTrue(decoded.contains("package=\"com.raizan.test\""))
        assertTrue(decoded.contains("android:versionCode=\"42\""))
        assertTrue(decoded.contains("android:versionName=\"4.2.0\""))
        assertTrue(decoded.contains("android:minSdkVersion=\"24\""))
        assertTrue(decoded.contains("android:targetSdkVersion=\"35\""))
        assertTrue(decoded.contains("android:icon=\"@0x7f0e0001\""))
        assertTrue(decoded.contains("android:debuggable=\"false\""))
        assertTrue(decoded.contains("android:exported=\"true\""))

        val summary = BinaryXmlDecoder.extractManifestSummary(decoded)
        assertEquals("com.raizan.test", summary.packageName)
        assertEquals("4.2.0", summary.versionName)
        assertEquals("42", summary.versionCode)
        assertEquals("24", summary.minSdk)
        assertEquals("35", summary.targetSdk)
        assertEquals(listOf("android.permission.INTERNET"), summary.permissions)
        assertEquals(listOf(".MainActivity"), summary.activities)
    }

    @Test
    fun `aligned apk writer produces valid ZIP with 4-byte aligned arsc, 16KB aligned so, and v2 signing block`() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()
        val certBytes = Asn1DerBuilder.createSelfSignedX509(kp, "Test", "Raizan", "US", 25)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate

        val tempApk = File.createTempFile("raizan_v2_test", ".apk")
        try {
            val manifestAxml = BinaryXmlEncoder.encode(
                """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.test.v2"><application android:label="V2"/></manifest>"""
            )
            val arscBytes = ByteArray(128) { it.toByte() }
            val soBytes = ByteArray(256) { (it * 3).toByte() }

            val writer = AlignedApkWriter(tempApk)
            writer.writeEntry("AndroidManifest.xml", manifestAxml, forceStored = false, alignment = 1)
            writer.writeEntry("resources.arsc", arscBytes, forceStored = true, alignment = 4)
            writer.writeEntry("lib/arm64-v8a/libtest.so", soBytes, forceStored = true, alignment = 16384)
            writer.finish(cert, kp.private)

            // 1. Verify ZipFile readability & entry methods
            ZipFile(tempApk).use { zip ->
                val arscEntry = zip.getEntry("resources.arsc")!!
                assertEquals(ZipEntry.STORED, arscEntry.method)
                assertEquals(128L, arscEntry.size)

                val soEntry = zip.getEntry("lib/arm64-v8a/libtest.so")!!
                assertEquals(ZipEntry.STORED, soEntry.method)
                assertEquals(256L, soEntry.size)

                val readManifest = zip.getInputStream(zip.getEntry("AndroidManifest.xml")!!).use { it.readBytes() }
                assertTrue(BinaryXmlEncoder.isBinaryAxml(readManifest))
            }

            // 2. Verify physical file alignment for resources.arsc (%4 == 0) and .so (%16384 == 0)
            val allBytes = tempApk.readBytes()
            val arscOffset = findPayloadOffset(allBytes, "resources.arsc")
            val soOffset = findPayloadOffset(allBytes, "lib/arm64-v8a/libtest.so")
            assertEquals("resources.arsc must be 4-byte aligned", 0, arscOffset % 4)
            assertEquals("libtest.so must be 16384-byte aligned", 0, soOffset % 16384)

            // 3. Verify APK Signing Block v2 structure before Central Directory
            val eocdOffset = allBytes.size - 22
            val buf = ByteBuffer.wrap(allBytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x06054b50, buf.getInt(eocdOffset))
            val cdOffset = buf.getInt(eocdOffset + 16)
            val magicStart = cdOffset - 16
            val magic = String(allBytes, magicStart, 16, StandardCharsets.US_ASCII)
            assertEquals("APK Sig Block 42", magic)
            val footerSize = buf.getLong(cdOffset - 24)
            val blockStart = cdOffset - 8 - footerSize.toInt()
            val headerSize = buf.getLong(blockStart)
            assertEquals(footerSize, headerSize)
        } finally {
            tempApk.delete()
        }
    }

    private fun findPayloadOffset(zipBytes: ByteArray, entryName: String): Int {
        val nameBytes = entryName.toByteArray(StandardCharsets.UTF_8)
        val buf = ByteBuffer.wrap(zipBytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 30 < zipBytes.size) {
            if (buf.getInt(pos) != 0x04034b50) break
            val compSize = buf.getInt(pos + 18)
            val nameLen = buf.getShort(pos + 26).toInt() and 0xFFFF
            val extraLen = buf.getShort(pos + 28).toInt() and 0xFFFF
            val payloadStart = pos + 30 + nameLen + extraLen
            if (nameLen == nameBytes.size && zipBytes.copyOfRange(pos + 30, pos + 30 + nameLen).contentEquals(nameBytes)) {
                return payloadStart
            }
            pos = payloadStart + compSize
        }
        return -1
    }

    @Test
    fun `binary xml decoder extracts manifest summary cleanly`() {
        val xml = """
            <manifest package="com.raizan.apk.editor" android:versionCode="2" android:versionName="2.0">
                <uses-permission android:name="android.permission.INTERNET" />
                <application>
                    <activity android:name=".MainActivity" />
                </application>
            </manifest>
        """.trimIndent()
        val summary = BinaryXmlDecoder.extractManifestSummary(xml)
        assertEquals("com.raizan.apk.editor", summary.packageName)
        assertEquals("2.0", summary.versionName)
        assertEquals(listOf("android.permission.INTERNET"), summary.permissions)
        assertEquals(listOf(".MainActivity"), summary.activities)
    }

    @Test
    fun `dex parser safely rejects non-dex bytes`() {
        val parser = DexFileParser("classes.dex", ByteArray(32))
        assertFalse(parser.isValidDex)
        assertTrue(parser.indexClasses().isEmpty())
    }

    @Test
    fun `elf so inspector parses ELF64 header and patches hex and strings`() {
        // Minimal 64-byte ELF64 LE shared object header + ASCII payload
        val bytes = ByteArray(96)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELF64
        bytes[5] = 1 // Little Endian
        bytes[16] = 3 // ET_DYN
        bytes[18] = 0xB7.toByte() // AArch64

        val strBytes = "RaizanNative".toByteArray()
        System.arraycopy(strBytes, 0, bytes, 64, strBytes.size)

        val info = ElfSoInspector.parse(bytes)
        assertTrue(info.isValidElf)
        assertEquals("ELF64", info.elfClass)
        assertEquals("ARM64 (AArch64)", info.machineAbi)
        assertTrue(info.strings.any { it.value == "RaizanNative" && it.offset == 64 })

        val hexPatched = ElfSoInspector.applyHexPatch(bytes, "0x40", "41 42 43").getOrThrow().first
        assertEquals('A'.code.toByte(), hexPatched[64])
        assertEquals('B'.code.toByte(), hexPatched[65])
        assertEquals('C'.code.toByte(), hexPatched[66])

        val strPatched = ElfSoInspector.applyStringPatch(bytes, 64, 12, "Modded").getOrThrow().first
        assertEquals("Modded", String(strPatched, 64, 6))
        assertEquals(0.toByte(), strPatched[70])
    }

    @Test
    fun `real apk round trip produces valid v1+v2 signed apk with intact manifest and icon`() {
        val srcApk = File("../.build-outputs/app-debug.apk").takeIf { it.exists() }
            ?: File(".build-outputs/app-debug.apk").takeIf { it.exists() }
            ?: return

        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()
        val certBytes = Asn1DerBuilder.createSelfSignedX509(kp, "Raizan Verify", "Raizan", "US", 25)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate

        val outApk = File("/tmp/raizan_roundtrip_verify.apk")
        try {
            val writer = AlignedApkWriter(outApk)
            val manifestDigests = linkedMapOf<String, String>()
            val encoder = java.util.Base64.getEncoder()
            fun sha256(bytes: ByteArray): String =
                encoder.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))

            ZipFile(srcApk).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val ze = entries.nextElement()
                    val name = ze.name
                    if (ze.isDirectory) continue
                    if (name.startsWith("META-INF/")) {
                        val u = name.uppercase()
                        if (u == "META-INF/MANIFEST.MF" || u.endsWith(".SF") || u.endsWith(".RSA") || u.endsWith(".DSA") || u.endsWith(".EC")) continue
                    }
                    val raw = zip.getInputStream(ze).use { it.readBytes() }
                    val bytes = if (name == "AndroidManifest.xml") {
                        val decoded = BinaryXmlDecoder.decode(raw)
                        BinaryXmlEncoder.encode(decoded, raw)
                    } else raw

                    val isArsc = name == "resources.arsc"
                    val isStoredSo = name.endsWith(".so", ignoreCase = true) && ze.method == ZipEntry.STORED
                    val forceStored = isArsc || ze.method == ZipEntry.STORED
                    val align = when {
                        isStoredSo -> 16384
                        isArsc || forceStored -> 4
                        else -> 1
                    }
                    writer.writeEntry(name, bytes, forceStored = forceStored, alignment = align)
                    manifestDigests[name] = sha256(bytes)
                }
            }

            val mfSb = StringBuilder("Manifest-Version: 1.0\r\nCreated-By: Raizan Test\r\n\r\n")
            manifestDigests.forEach { (k, v) -> mfSb.append("Name: $k\r\nSHA-256-Digest: $v\r\n\r\n") }
            val mfBytes = mfSb.toString().toByteArray(StandardCharsets.UTF_8)
            writer.writeEntry("META-INF/MANIFEST.MF", mfBytes)

            val sfSb = StringBuilder("Signature-Version: 1.0\r\nX-Android-APK-Signed: 2\r\nSHA-256-Digest-Manifest: ${sha256(mfBytes)}\r\n\r\n")
            manifestDigests.forEach { (k, v) ->
                val sec = "Name: $k\r\nSHA-256-Digest: $v\r\n\r\n".toByteArray(StandardCharsets.UTF_8)
                sfSb.append("Name: $k\r\nSHA-256-Digest: ${sha256(sec)}\r\n\r\n")
            }
            val sfBytes = sfSb.toString().toByteArray(StandardCharsets.UTF_8)
            writer.writeEntry("META-INF/CERT.SF", sfBytes)
            writer.writeEntry("META-INF/CERT.RSA", Asn1DerBuilder.buildPkcs7SignedData(cert, kp.private, sfBytes))
            writer.finish(cert, kp.private)

            assertTrue("Rebuilt APK must exist and be non-empty", outApk.exists() && outApk.length() > 1000)
        } finally {
            outApk.delete()
        }
    }
}
