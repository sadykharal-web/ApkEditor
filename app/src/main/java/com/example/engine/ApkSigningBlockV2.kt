package com.example.engine

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Writes aligned ZIP entries (STORED + 4-byte/4096-byte aligned for resources.arsc and native libs)
 * and appends an AOSP-compliant APK Signature Scheme v2 block ("APK Sig Block 42").
 */
class AlignedApkWriter(private val outFile: File) {

    private data class CdRecord(
        val nameBytes: ByteArray,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long
    )

    private val records = mutableListOf<CdRecord>()
    private val out = BufferedOutputStream(FileOutputStream(outFile), 64 * 1024)
    private var currentOffset: Long = 0L
    private var closed = false

    fun writeEntry(
        path: String,
        bytes: ByteArray,
        forceStored: Boolean = false,
        alignment: Int = 4
    ) {
        check(!closed) { "AlignedApkWriter already finalized" }
        val nameBytes = path.toByteArray(StandardCharsets.UTF_8)
        val crc32 = CRC32().apply { update(bytes) }.value
        val uncompressedSize = bytes.size.toLong()

        val compressedBytes: ByteArray
        val method: Int
        if (forceStored) {
            compressedBytes = bytes
            method = METHOD_STORED
        } else {
            val deflated = rawDeflate(bytes)
            if (deflated.size < bytes.size) {
                compressedBytes = deflated
                method = METHOD_DEFLATED
            } else {
                compressedBytes = bytes
                method = METHOD_STORED
            }
        }

        val effectiveAlign = if (method == METHOD_STORED && alignment > 1) alignment else 1
        val headerBase = 30L + nameBytes.size
        val extraPadLen = if (effectiveAlign > 1) {
            val rem = ((currentOffset + headerBase) % effectiveAlign).toInt()
            if (rem == 0) 0 else effectiveAlign - rem
        } else {
            0
        }

        val localHeaderOffset = currentOffset
        val lfh = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
        lfh.putInt(0x04034b50) // Local File Header signature
        lfh.putShort(20.toShort()) // version needed
        lfh.putShort(0x0800.toShort()) // UTF-8 filename flag
        lfh.putShort(method.toShort())
        lfh.putShort(0.toShort()) // modTime
        lfh.putShort(0x0021.toShort()) // modDate (1980-01-01)
        lfh.putInt(crc32.toInt())
        lfh.putInt(compressedBytes.size)
        lfh.putInt(uncompressedSize.toInt())
        lfh.putShort(nameBytes.size.toShort())
        lfh.putShort(extraPadLen.toShort())

        out.write(lfh.array())
        out.write(nameBytes)
        if (extraPadLen > 0) {
            out.write(ByteArray(extraPadLen))
        }
        out.write(compressedBytes)

        currentOffset += 30L + nameBytes.size + extraPadLen + compressedBytes.size
        records.add(
            CdRecord(
                nameBytes = nameBytes,
                method = method,
                crc = crc32,
                compressedSize = compressedBytes.size.toLong(),
                uncompressedSize = uncompressedSize,
                localHeaderOffset = localHeaderOffset
            )
        )
    }

    /**
     * Flushes ZIP entries (Section 1), optionally signs with APK Signature Scheme v2,
     * and writes Central Directory + EOCD.
     */
    fun finish(cert: X509Certificate?, privateKey: PrivateKey?) {
        if (closed) return
        closed = true
        out.flush()
        out.close()

        val section1Size = currentOffset
        val cdBytes = buildCentralDirectory()

        val sigBlock = if (cert != null && privateKey != null) {
            val eocdForDigest = buildEocd(records.size, cdBytes.size.toLong(), section1Size)
            ApkSigningBlockV2.buildSigningBlock(
                apkFileSection1 = outFile,
                section1Size = section1Size,
                centralDirBytes = cdBytes,
                eocdForDigest = eocdForDigest,
                cert = cert,
                privateKey = privateKey
            )
        } else {
            ByteArray(0)
        }

        val finalCdOffset = section1Size + sigBlock.size
        val finalEocd = buildEocd(records.size, cdBytes.size.toLong(), finalCdOffset)

        FileOutputStream(outFile, true).use { appendOut ->
            if (sigBlock.isNotEmpty()) {
                appendOut.write(sigBlock)
            }
            appendOut.write(cdBytes)
            appendOut.write(finalEocd)
            appendOut.flush()
        }
    }

    private fun buildCentralDirectory(): ByteArray {
        val baos = ByteArrayOutputStream(records.size * 64)
        for (rec in records) {
            val cd = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
            cd.putInt(0x02014b50) // Central Directory File Header signature
            cd.putShort(20.toShort()) // version made by
            cd.putShort(20.toShort()) // version needed
            cd.putShort(0x0800.toShort()) // UTF-8 filename flag
            cd.putShort(rec.method.toShort())
            cd.putShort(0.toShort()) // modTime
            cd.putShort(0x0021.toShort()) // modDate
            cd.putInt(rec.crc.toInt())
            cd.putInt(rec.compressedSize.toInt())
            cd.putInt(rec.uncompressedSize.toInt())
            cd.putShort(rec.nameBytes.size.toShort())
            cd.putShort(0.toShort()) // extra len
            cd.putShort(0.toShort()) // comment len
            cd.putShort(0.toShort()) // disk start
            cd.putShort(0.toShort()) // internal attrs
            cd.putInt(0) // external attrs
            cd.putInt(rec.localHeaderOffset.toInt())
            baos.write(cd.array())
            baos.write(rec.nameBytes)
        }
        return baos.toByteArray()
    }

    private fun buildEocd(entryCount: Int, cdSize: Long, cdOffset: Long): ByteArray {
        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        eocd.putInt(0x06054b50) // EOCD signature
        eocd.putShort(0.toShort())
        eocd.putShort(0.toShort())
        eocd.putShort(entryCount.toShort())
        eocd.putShort(entryCount.toShort())
        eocd.putInt(cdSize.toInt())
        eocd.putInt(cdOffset.toInt())
        eocd.putShort(0.toShort())
        return eocd.array()
    }

    private fun rawDeflate(input: ByteArray): ByteArray {
        if (input.isEmpty()) return input
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val baos = ByteArrayOutputStream(input.size)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) baos.write(buf, 0, count)
            }
            baos.toByteArray()
        } finally {
            deflater.end()
        }
    }

    companion object {
        private const val METHOD_STORED = 0
        private const val METHOD_DEFLATED = 8
    }
}

/**
 * Pure Kotlin APK Signature Scheme v2 ("APK Sig Block 42") block generator
 * using CHUNKED_SHA256 + RSA_PKCS1_V1_5_WITH_SHA256 (0x0103).
 */
object ApkSigningBlockV2 {

    private const val CHUNK_SIZE_BYTES = 1024 * 1024 // 1 MB
    private const val APK_SIGNATURE_SCHEME_V2_BLOCK_ID = 0x7109871a
    private const val SIG_RSA_PKCS1_V1_5_WITH_SHA256 = 0x0103
    private val MAGIC = "APK Sig Block 42".toByteArray(StandardCharsets.US_ASCII)

    fun buildSigningBlock(
        apkFileSection1: File,
        section1Size: Long,
        centralDirBytes: ByteArray,
        eocdForDigest: ByteArray,
        cert: X509Certificate,
        privateKey: PrivateKey
    ): ByteArray {
        val contentDigest = computeChunkedSha256(
            apkFileSection1 = apkFileSection1,
            section1Size = section1Size,
            centralDirBytes = centralDirBytes,
            eocdForDigest = eocdForDigest
        )

        val digestEntry = lenPrefixed(
            concat(
                intLe(SIG_RSA_PKCS1_V1_5_WITH_SHA256),
                lenPrefixed(contentDigest)
            )
        )
        val digests = lenPrefixed(digestEntry)
        val certificates = lenPrefixed(lenPrefixed(cert.encoded))
        val additionalAttrs = lenPrefixed(ByteArray(0))

        val signedData = concat(digests, certificates, additionalAttrs)

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(signedData)
        val signatureBytes = signer.sign()

        val sigEntry = lenPrefixed(
            concat(
                intLe(SIG_RSA_PKCS1_V1_5_WITH_SHA256),
                lenPrefixed(signatureBytes)
            )
        )
        val signatures = lenPrefixed(sigEntry)
        val publicKey = lenPrefixed(cert.publicKey.encoded)

        val signerBlock = lenPrefixed(
            concat(
                lenPrefixed(signedData),
                signatures,
                publicKey
            )
        )
        val signers = lenPrefixed(signerBlock)
        val v2SchemeValue = lenPrefixed(signers)

        // ID-value pair: uint64 pairSize + uint32 id + value
        val pairSize = 4L + v2SchemeValue.size.toLong()
        val pairBytes = concat(
            longLe(pairSize),
            intLe(APK_SIGNATURE_SCHEME_V2_BLOCK_ID),
            v2SchemeValue
        )

        // Block size field covers everything after the first uint64 size field
        val sizeOfBlock = pairBytes.size.toLong() + 8L + MAGIC.size.toLong()
        return concat(
            longLe(sizeOfBlock),
            pairBytes,
            longLe(sizeOfBlock),
            MAGIC
        )
    }

    private fun computeChunkedSha256(
        apkFileSection1: File,
        section1Size: Long,
        centralDirBytes: ByteArray,
        eocdForDigest: ByteArray
    ): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val chunkDigestsOut = ByteArrayOutputStream()
        var chunkCount = 0
        val buf = ByteArray(CHUNK_SIZE_BYTES)

        fun digestChunk(data: ByteArray, length: Int) {
            md.reset()
            md.update(0xA5.toByte())
            md.update(intLe(length))
            md.update(data, 0, length)
            chunkDigestsOut.write(md.digest())
            chunkCount++
        }

        // Section 1: ZIP entries from disk
        FileInputStream(apkFileSection1).use { fis ->
            var remaining = section1Size
            while (remaining > 0) {
                val toRead = minOf(remaining, CHUNK_SIZE_BYTES.toLong()).toInt()
                var readTotal = 0
                while (readTotal < toRead) {
                    val n = fis.read(buf, readTotal, toRead - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                if (readTotal > 0) {
                    digestChunk(buf, readTotal)
                    remaining -= readTotal
                } else {
                    break
                }
            }
        }

        // Section 3: Central Directory
        digestSliceInChunks(centralDirBytes, md, chunkDigestsOut) { chunkCount += it }

        // Section 4: EOCD (with CD offset pointing to start of APK Signing Block = section1Size)
        digestSliceInChunks(eocdForDigest, md, chunkDigestsOut) { chunkCount += it }

        md.reset()
        md.update(0x5A.toByte())
        md.update(intLe(chunkCount))
        md.update(chunkDigestsOut.toByteArray())
        return md.digest()
    }

    private fun digestSliceInChunks(
        slice: ByteArray,
        md: MessageDigest,
        out: ByteArrayOutputStream,
        onChunksAdded: (Int) -> Unit
    ) {
        var offset = 0
        var added = 0
        while (offset < slice.size) {
            val len = minOf(CHUNK_SIZE_BYTES, slice.size - offset)
            md.reset()
            md.update(0xA5.toByte())
            md.update(intLe(len))
            md.update(slice, offset, len)
            out.write(md.digest())
            offset += len
            added++
        }
        onChunksAdded(added)
    }

    private fun lenPrefixed(data: ByteArray): ByteArray = concat(intLe(data.size), data)

    private fun intLe(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun longLe(v: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

    private fun concat(vararg parts: ByteArray): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, pos, p.size)
            pos += p.size
        }
        return out
    }
}
