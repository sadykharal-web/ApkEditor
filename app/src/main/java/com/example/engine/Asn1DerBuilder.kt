package com.example.engine

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure Kotlin ASN.1 DER encoder for generating standard X.509 v3 certificates
 * and PKCS#7 / CMS SignedData blocks (META-INF/CERT.RSA) without relying on
 * internal JDK sun.security.* classes.
 */
object Asn1DerBuilder {

    private val OID_SHA256_WITH_RSA = intArrayOf(1, 2, 840, 113549, 1, 1, 11)
    private val OID_SHA256 = intArrayOf(2, 16, 840, 1, 101, 3, 4, 2, 1)
    private val OID_RSA_ENCRYPTION = intArrayOf(1, 2, 840, 113549, 1, 1, 1)
    private val OID_PKCS7_DATA = intArrayOf(1, 2, 840, 113549, 1, 7, 1)
    private val OID_PKCS7_SIGNED_DATA = intArrayOf(1, 2, 840, 113549, 1, 7, 2)
    private val OID_CN = intArrayOf(2, 5, 4, 3)
    private val OID_O = intArrayOf(2, 5, 4, 10)
    private val OID_C = intArrayOf(2, 5, 4, 6)

    fun createSelfSignedX509(
        keyPair: KeyPair,
        commonName: String,
        organization: String,
        country: String,
        validityYears: Int
    ): ByteArray {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + validityYears.toLong() * 365L * 24L * 3600L * 1000L)
        val serial = BigInteger(63, java.security.SecureRandom()).abs().add(BigInteger.ONE)

        val versionExplicit = tlv(0xA0, integer(BigInteger.valueOf(2))) // v3 = 2
        val serialDer = integer(serial)
        val sigAlgSeq = sequence(oid(OID_SHA256_WITH_RSA), nullDer())
        val nameDer = buildX500Name(commonName, organization, country)
        val validityDer = sequence(x509Time(notBefore), x509Time(notAfter))
        val spkiDer = keyPair.public.encoded

        val tbsCert = sequence(
            versionExplicit,
            serialDer,
            sigAlgSeq,
            nameDer,
            validityDer,
            nameDer,
            spkiDer
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCert)
        val sigBytes = signer.sign()

        return sequence(
            tbsCert,
            sigAlgSeq,
            bitString(sigBytes)
        )
    }

    fun buildPkcs7SignedData(
        cert: X509Certificate,
        privateKey: PrivateKey,
        sfBytes: ByteArray
    ): ByteArray {
        val sha256Alg = sequence(oid(OID_SHA256), nullDer())
        val rsaAlg = sequence(oid(OID_RSA_ENCRYPTION), nullDer())

        // Compute direct signature over CERT.SF bytes
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(sfBytes)
        val signatureBytes = signer.sign()

        val issuerAndSerial = sequence(
            cert.issuerX500Principal.encoded,
            integer(cert.serialNumber)
        )

        val signerInfo = sequence(
            integer(BigInteger.ONE), // version = 1
            issuerAndSerial,
            sha256Alg,
            rsaAlg,
            octetString(signatureBytes)
        )

        val contentInfo = sequence(oid(OID_PKCS7_DATA))
        val certificatesImplicit = tlv(0xA0, cert.encoded)

        val signedData = sequence(
            integer(BigInteger.ONE), // version = 1
            set(sha256Alg), // digestAlgorithms
            contentInfo,
            certificatesImplicit,
            set(signerInfo)
        )

        return sequence(
            oid(OID_PKCS7_SIGNED_DATA),
            tlv(0xA0, signedData)
        )
    }

    private fun buildX500Name(cn: String, org: String, country: String): ByteArray {
        val rdns = mutableListOf<ByteArray>()
        if (country.isNotBlank()) {
            rdns.add(set(sequence(oid(OID_C), printableString(country.take(2).uppercase()))))
        }
        if (org.isNotBlank()) {
            rdns.add(set(sequence(oid(OID_O), utf8String(org))))
        }
        rdns.add(set(sequence(oid(OID_CN), utf8String(cn.ifBlank { "Raizan Debug" }))))
        return sequence(*rdns.toTypedArray())
    }

    private fun sequence(vararg items: ByteArray): ByteArray = tlv(0x30, concat(*items))
    private fun set(vararg items: ByteArray): ByteArray = tlv(0x31, concat(*items))
    private fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())
    private fun octetString(bytes: ByteArray): ByteArray = tlv(0x04, bytes)
    private fun nullDer(): ByteArray = byteArrayOf(0x05, 0x00)
    private fun utf8String(str: String): ByteArray = tlv(0x0C, str.toByteArray(StandardCharsets.UTF_8))
    private fun printableString(str: String): ByteArray = tlv(0x13, str.toByteArray(StandardCharsets.US_ASCII))

    private fun bitString(bytes: ByteArray): ByteArray {
        val out = ByteArray(bytes.size + 1)
        out[0] = 0x00 // zero unused bits
        System.arraycopy(bytes, 0, out, 1, bytes.size)
        return tlv(0x03, out)
    }

    private fun x509Time(date: Date): ByteArray {
        val tz = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(tz, Locale.US).apply { time = date }
        val year = cal.get(Calendar.YEAR)
        return if (year >= 2050) {
            val sdf = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = tz }
            tlv(0x18, sdf.format(date).toByteArray(StandardCharsets.US_ASCII))
        } else {
            val sdf = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = tz }
            tlv(0x17, sdf.format(date).toByteArray(StandardCharsets.US_ASCII))
        }
    }

    private fun oid(parts: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(parts[0] * 40 + parts[1])
        for (i in 2 until parts.size) {
            encodeBase128(out, parts[i])
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun encodeBase128(out: ByteArrayOutputStream, value: Int) {
        if (value == 0) {
            out.write(0)
            return
        }
        val stack = IntArray(5)
        var idx = 0
        var v = value
        while (v > 0) {
            stack[idx++] = v and 0x7F
            v = v ushr 7
        }
        for (i in idx - 1 downTo 0) {
            val b = stack[i] or (if (i > 0) 0x80 else 0)
            out.write(b)
        }
    }

    private fun tlv(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = value.size
        when {
            len < 128 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(value)
        return out.toByteArray()
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (arr in arrays) out.write(arr)
        return out.toByteArray()
    }

    fun sha256Base64(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
    }
}
