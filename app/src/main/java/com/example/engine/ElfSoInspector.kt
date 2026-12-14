package com.example.engine

import com.example.model.ElfHeaderInfo
import com.example.model.ElfSectionInfo
import com.example.model.ElfStringEntry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin ELF32 / ELF64 binary parser and in-place Hex / String patcher
 * for Android native shared libraries (.so binaries under lib/).
 */
object ElfSoInspector {

    fun parse(bytes: ByteArray): ElfHeaderInfo {
        if (bytes.size < 52 ||
            bytes[0] != 0x7F.toByte() ||
            bytes[1] != 'E'.code.toByte() ||
            bytes[2] != 'L'.code.toByte() ||
            bytes[3] != 'F'.code.toByte()
        ) {
            return ElfHeaderInfo(
                isValidElf = false,
                elfClass = "Raw Binary",
                endianness = "Unknown",
                machineAbi = "Non-ELF",
                elfType = "Binary Blob",
                entryPointHex = "0x0",
                sectionCount = 0,
                programHeaderCount = 0,
                sections = emptyList(),
                strings = extractAsciiStrings(bytes, 0, bytes.size, 300)
            )
        }

        val is64Bit = (bytes[4].toInt() and 0xFF) == 2
        val isLittleEndian = (bytes[5].toInt() and 0xFF) == 1
        val order = if (isLittleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val buf = ByteBuffer.wrap(bytes).order(order)

        val eType = buf.getShort(16).toInt() and 0xFFFF
        val eMachine = buf.getShort(18).toInt() and 0xFFFF

        val entryPoint: Long
        val shOff: Long
        val phNum: Int
        val shEntSize: Int
        val shNum: Int
        val shStrNdx: Int

        if (is64Bit && bytes.size >= 64) {
            entryPoint = buf.getLong(24)
            shOff = buf.getLong(40)
            phNum = buf.getShort(56).toInt() and 0xFFFF
            shEntSize = buf.getShort(58).toInt() and 0xFFFF
            shNum = buf.getShort(60).toInt() and 0xFFFF
            shStrNdx = buf.getShort(62).toInt() and 0xFFFF
        } else {
            entryPoint = (buf.getInt(24).toLong() and 0xFFFFFFFFL)
            shOff = (buf.getInt(32).toLong() and 0xFFFFFFFFL)
            phNum = buf.getShort(44).toInt() and 0xFFFF
            shEntSize = buf.getShort(46).toInt() and 0xFFFF
            shNum = buf.getShort(48).toInt() and 0xFFFF
            shStrNdx = buf.getShort(50).toInt() and 0xFFFF
        }

        val sections = parseSections(bytes, buf, is64Bit, shOff, shEntSize, shNum, shStrNdx)

        // Extract printable strings primarily from .rodata and .dynstr if found, else full binary
        val roSections = sections.filter { it.name == ".rodata" || it.name == ".dynstr" || it.name == ".data" }
        val strings = if (roSections.isNotEmpty()) {
            roSections.flatMap { sec ->
                extractAsciiStrings(
                    bytes = bytes,
                    startOffset = sec.offset.toInt().coerceIn(0, bytes.size),
                    endOffset = (sec.offset + sec.size).toInt().coerceIn(0, bytes.size),
                    maxCount = 150
                )
            }.take(350)
        } else {
            extractAsciiStrings(bytes, 0, minOf(bytes.size, 262_144), 300)
        }

        return ElfHeaderInfo(
            isValidElf = true,
            elfClass = if (is64Bit) "ELF64" else "ELF32",
            endianness = if (isLittleEndian) "Little Endian (LSB)" else "Big Endian (MSB)",
            machineAbi = mapMachine(eMachine),
            elfType = mapType(eType),
            entryPointHex = "0x${entryPoint.toULong().toString(16)}",
            sectionCount = shNum,
            programHeaderCount = phNum,
            sections = sections,
            strings = strings
        )
    }

    private fun parseSections(
        bytes: ByteArray,
        buf: ByteBuffer,
        is64Bit: Boolean,
        shOff: Long,
        shEntSize: Int,
        shNum: Int,
        shStrNdx: Int
    ): List<ElfSectionInfo> {
        if (shOff <= 0 || shNum <= 0 || shEntSize < 40) return emptyList()
        if (shOff + shNum.toLong() * shEntSize > bytes.size) return emptyList()

        // Read .shstrtab bounds first
        var strTabOffset = -1L
        var strTabSize = 0L
        if (shStrNdx in 0 until shNum) {
            val strSecPos = (shOff + shStrNdx.toLong() * shEntSize).toInt()
            if (is64Bit && strSecPos + 64 <= bytes.size) {
                strTabOffset = buf.getLong(strSecPos + 24)
                strTabSize = buf.getLong(strSecPos + 32)
            } else if (!is64Bit && strSecPos + 40 <= bytes.size) {
                strTabOffset = buf.getInt(strSecPos + 16).toLong() and 0xFFFFFFFFL
                strTabSize = buf.getInt(strSecPos + 20).toLong() and 0xFFFFFFFFL
            }
        }

        val list = mutableListOf<ElfSectionInfo>()
        for (i in 0 until minOf(shNum, 80)) {
            val pos = (shOff + i.toLong() * shEntSize).toInt()
            if (pos + shEntSize > bytes.size) break

            val nameIdx = buf.getInt(pos)
            val sType = buf.getInt(pos + 4)
            val vAddr: Long
            val offset: Long
            val size: Long

            if (is64Bit) {
                vAddr = buf.getLong(pos + 16)
                offset = buf.getLong(pos + 24)
                size = buf.getLong(pos + 32)
            } else {
                vAddr = buf.getInt(pos + 12).toLong() and 0xFFFFFFFFL
                offset = buf.getInt(pos + 16).toLong() and 0xFFFFFFFFL
                size = buf.getInt(pos + 20).toLong() and 0xFFFFFFFFL
            }

            val secName = readCString(bytes, strTabOffset, strTabSize, nameIdx)
                .ifEmpty { if (i == 0) "<NULL>" else "sec_$i" }

            if (i > 0) {
                list.add(
                    ElfSectionInfo(
                        name = secName,
                        typeLabel = mapSectionType(sType),
                        offset = offset,
                        size = size,
                        virtualAddress = vAddr
                    )
                )
            }
        }
        return list
    }

    private fun readCString(bytes: ByteArray, tableOff: Long, tableSize: Long, index: Int): String {
        if (tableOff < 0 || index < 0) return ""
        val start = (tableOff + index).toInt()
        val limit = minOf(bytes.size, (tableOff + tableSize).toInt())
        if (start < 0 || start >= limit) return ""
        var end = start
        while (end < limit && bytes[end] != 0.toByte()) end++
        return String(bytes, start, end - start, StandardCharsets.US_ASCII)
    }

    fun extractAsciiStrings(
        bytes: ByteArray,
        startOffset: Int,
        endOffset: Int,
        maxCount: Int
    ): List<ElfStringEntry> {
        val result = mutableListOf<ElfStringEntry>()
        var i = startOffset.coerceAtLeast(0)
        val end = endOffset.coerceAtMost(bytes.size)

        while (i < end && result.size < maxCount) {
            val c = bytes[i].toInt() and 0xFF
            if (c in 32..126) {
                val strStart = i
                while (i < end && (bytes[i].toInt() and 0xFF) in 32..126 && (i - strStart) < 128) {
                    i++
                }
                val len = i - strStart
                if (len >= 4) {
                    val value = String(bytes, strStart, len, StandardCharsets.US_ASCII)
                    // Count trailing nulls if null-terminated string slot
                    var slotEnd = i
                    while (slotEnd < end && bytes[slotEnd] == 0.toByte() && (slotEnd - strStart) < 128) {
                        slotEnd++
                    }
                    result.add(
                        ElfStringEntry(
                            offset = strStart,
                            value = value,
                            maxSlotBytes = len
                        )
                    )
                }
            }
            i++
        }
        return result
    }

    fun applyHexPatch(
        source: ByteArray,
        offsetHex: String,
        hexBytesInput: String
    ): Result<Pair<ByteArray, Set<Int>>> {
        val cleanOff = offsetHex.trim().removePrefix("0x").removePrefix("0X")
        val offset = cleanOff.toIntOrNull(16)
            ?: return Result.failure(IllegalArgumentException("Invalid hex offset: $offsetHex"))

        val tokens = hexBytesInput.trim()
            .replace(",", " ")
            .replace(":", " ")
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

        if (tokens.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter at least one hex byte (e.g. 00 00 80 D2)"))
        }

        val patch = ByteArray(tokens.size)
        for (i in tokens.indices) {
            val t = tokens[i]
            if (t.length > 2) {
                return Result.failure(IllegalArgumentException("Invalid byte '$t' — use 2-digit hex bytes"))
            }
            val parsed = t.toIntOrNull(16)
                ?: return Result.failure(IllegalArgumentException("Invalid hex byte: '$t'"))
            patch[i] = parsed.toByte()
        }

        if (offset < 0 || offset + patch.size > source.size) {
            return Result.failure(
                IllegalArgumentException("Patch out of bounds (file size is 0x${source.size.toString(16)})")
            )
        }

        val updated = source.copyOf()
        val modified = mutableSetOf<Int>()
        for (i in patch.indices) {
            updated[offset + i] = patch[i]
            modified.add(offset + i)
        }
        return Result.success(updated to modified)
    }

    fun applyStringPatch(
        source: ByteArray,
        offset: Int,
        maxSlotBytes: Int,
        newText: String
    ): Result<Pair<ByteArray, Set<Int>>> {
        val encoded = newText.toByteArray(StandardCharsets.UTF_8)
        if (encoded.size > maxSlotBytes) {
            return Result.failure(
                IllegalArgumentException("Text is ${encoded.size} bytes; max in-place slot is $maxSlotBytes bytes.")
            )
        }
        if (offset < 0 || offset + maxSlotBytes > source.size) {
            return Result.failure(IllegalArgumentException("String offset out of bounds."))
        }

        val updated = source.copyOf()
        val modified = mutableSetOf<Int>()
        for (i in 0 until maxSlotBytes) {
            updated[offset + i] = if (i < encoded.size) encoded[i] else 0.toByte()
            modified.add(offset + i)
        }
        return Result.success(updated to modified)
    }

    private fun mapMachine(machine: Int): String = when (machine) {
        0xB7 -> "ARM64 (AArch64)"
        0x28 -> "ARMv7 (armeabi-v7a)"
        0x3E -> "x86_64"
        0x03 -> "x86 (386)"
        0xF3 -> "RISC-V"
        else -> "Machine 0x${machine.toString(16)}"
    }

    private fun mapType(type: Int): String = when (type) {
        1 -> "ET_REL (Relocatable)"
        2 -> "ET_EXEC (Executable)"
        3 -> "ET_DYN (Shared Object .so)"
        else -> "Type $type"
    }

    private fun mapSectionType(type: Int): String = when (type) {
        1 -> "PROGBITS"
        2 -> "SYMTAB"
        3 -> "STRTAB"
        4 -> "RELA"
        6 -> "DYNAMIC"
        7 -> "NOTE"
        8 -> "NOBITS"
        9 -> "REL"
        11 -> "DYNSYM"
        14 -> "INIT_ARRAY"
        15 -> "FINI_ARRAY"
        else -> "0x${type.toString(16)}"
    }
}
