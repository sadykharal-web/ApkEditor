package com.example

import com.example.engine.Asn1DerBuilder
import com.example.engine.BinaryXmlDecoder
import com.example.engine.DexFileParser
import com.example.engine.SmaliDebuggerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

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
    fun `asn1 der builder produces valid X509 certificate and PKCS7 block`() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        val certBytes = Asn1DerBuilder.createSelfSignedX509(
            keyPair = kp,
            commonName = "Raizan Test",
            organization = "Raizan",
            country = "US",
            validityYears = 10
        )

        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
        cert.verify(kp.public)
        assertTrue(cert.subjectX500Principal.name.contains("Raizan Test"))

        val pkcs7 = Asn1DerBuilder.buildPkcs7SignedData(cert, kp.private, "MANIFEST_SF".toByteArray())
        val parsedCerts = cf.generateCertificates(ByteArrayInputStream(pkcs7))
        assertFalse(parsedCerts.isEmpty())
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
}
