package com.example.engine

import com.example.model.DexClassInfo
import com.example.model.DexMethodInfo
import com.example.model.SmaliInstruction
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Parses real Android .dex files (Dalvik Executable format 035-039) and disassembles
 * class method bytecode into authentic Smali instructions.
 */
class DexFileParser(
    private val dexFileName: String,
    private val bytes: ByteArray
) {
    private val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    val isValidDex: Boolean
    private var stringIdsSize = 0
    private var stringIdsOff = 0
    private var typeIdsSize = 0
    private var typeIdsOff = 0
    private var protoIdsSize = 0
    private var protoIdsOff = 0
    private var fieldIdsSize = 0
    private var fieldIdsOff = 0
    private var methodIdsSize = 0
    private var methodIdsOff = 0
    private var classDefsSize = 0
    private var classDefsOff = 0

    private val stringCache = HashMap<Int, String>()
    private val typeCache = HashMap<Int, String>()

    init {
        isValidDex = bytes.size >= 112 &&
            bytes[0] == 'd'.code.toByte() &&
            bytes[1] == 'e'.code.toByte() &&
            bytes[2] == 'x'.code.toByte() &&
            bytes[3] == '\n'.code.toByte()

        if (isValidDex) {
            stringIdsSize = readInt(56)
            stringIdsOff = readInt(60)
            typeIdsSize = readInt(64)
            typeIdsOff = readInt(68)
            protoIdsSize = readInt(72)
            protoIdsOff = readInt(76)
            fieldIdsSize = readInt(80)
            fieldIdsOff = readInt(84)
            methodIdsSize = readInt(88)
            methodIdsOff = readInt(92)
            classDefsSize = readInt(96)
            classDefsOff = readInt(100)
        }
    }

    fun indexClasses(limit: Int = 800): List<DexClassInfo> {
        if (!isValidDex) return emptyList()
        val count = minOf(classDefsSize, limit)
        val classes = ArrayList<DexClassInfo>(count)

        for (i in 0 until count) {
            val base = classDefsOff + i * 32
            if (base + 32 > bytes.size) break
            val classIdx = readInt(base)
            val accessFlags = readInt(base + 4)
            val superIdx = readInt(base + 8)
            val classDataOff = readInt(base + 24)

            val descriptor = getType(classIdx)
            val superDescriptor = if (superIdx >= 0) getType(superIdx) else "Ljava/lang/Object;"

            classes.add(
                DexClassInfo(
                    dexFileName = dexFileName,
                    descriptor = descriptor,
                    superDescriptor = superDescriptor,
                    accessFlags = accessFlags,
                    classDefIndex = i,
                    classDataOffset = classDataOff,
                    methods = emptyList(),
                    isDisassembled = false
                )
            )
        }
        return classes
    }

    fun disassembleClass(classInfo: DexClassInfo): DexClassInfo {
        if (!isValidDex || classInfo.isDisassembled) return classInfo
        if (classInfo.classDataOffset <= 0 || classInfo.classDataOffset >= bytes.size) {
            return classInfo.copy(isDisassembled = true)
        }

        val reader = UlebReader(classInfo.classDataOffset)
        val staticFieldsSize = reader.readUleb128()
        val instanceFieldsSize = reader.readUleb128()
        val directMethodsSize = reader.readUleb128()
        val virtualMethodsSize = reader.readUleb128()

        // Skip fields (2 uleb128 each)
        repeat(staticFieldsSize + instanceFieldsSize) {
            reader.readUleb128()
            reader.readUleb128()
        }

        val methods = ArrayList<DexMethodInfo>(directMethodsSize + virtualMethodsSize)
        var methodIdx = 0
        repeat(directMethodsSize) {
            methodIdx += reader.readUleb128()
            val accessFlags = reader.readUleb128()
            val codeOff = reader.readUleb128()
            methods.add(parseMethod(methodIdx, accessFlags, codeOff, isDirect = true, classInfo.descriptor))
        }

        methodIdx = 0
        repeat(virtualMethodsSize) {
            methodIdx += reader.readUleb128()
            val accessFlags = reader.readUleb128()
            val codeOff = reader.readUleb128()
            methods.add(parseMethod(methodIdx, accessFlags, codeOff, isDirect = false, classInfo.descriptor))
        }

        return classInfo.copy(methods = methods, isDisassembled = true)
    }

    private fun parseMethod(
        methodIdx: Int,
        accessFlags: Int,
        codeOff: Int,
        isDirect: Boolean,
        classDescriptor: String
    ): DexMethodInfo {
        val (name, returnType, params) = getMethodSignature(methodIdx)
        val flagsStr = formatAccessFlags(accessFlags)
        val smaliHeader = buildString {
            append(".class $classDescriptor\n")
            append(".method ")
            if (flagsStr.isNotEmpty()) append("$flagsStr ")
            append("$name(${params.joinToString("")})$returnType\n")
        }

        if (codeOff <= 0 || codeOff + 16 > bytes.size) {
            val abstractSmali = "$smaliHeader    # native or abstract method\n.end method"
            return DexMethodInfo(
                name = name,
                returnType = returnType,
                parameters = params,
                accessFlags = accessFlags,
                registersCount = 0,
                insCount = 0,
                isDirect = isDirect,
                smaliSource = abstractSmali,
                instructions = emptyList()
            )
        }

        val registersCount = readUShort(codeOff)
        val insCount = readUShort(codeOff + 2)
        val insnsSize = readInt(codeOff + 12)
        val insnsStart = codeOff + 16
        val safeUnits = minOf(insnsSize, maxOf(0, (bytes.size - insnsStart) / 2))
        val units = ShortArray(safeUnits) { idx -> readShort(insnsStart + idx * 2) }

        val instructions = disassembleUnits(units)
        val locals = maxOf(0, registersCount - insCount)

        val fullSmali = buildString {
            append(smaliHeader)
            append("    .registers $registersCount\n")
            append("    .locals $locals\n\n")
            for (insn in instructions) {
                append("    ").append(insn.rawLine).append("\n")
            }
            append(".end method")
        }

        return DexMethodInfo(
            name = name,
            returnType = returnType,
            parameters = params,
            accessFlags = accessFlags,
            registersCount = registersCount,
            insCount = insCount,
            isDirect = isDirect,
            smaliSource = fullSmali,
            instructions = instructions
        )
    }

    private fun disassembleUnits(units: ShortArray): List<SmaliInstruction> {
        val list = ArrayList<SmaliInstruction>()
        var pc = 0
        var lineIdx = 0

        while (pc < units.size) {
            val codeUnit = units[pc].toInt() and 0xFFFF
            val opcode = codeUnit and 0xFF
            val addr = "0x${(pc * 2).toString(16).padStart(4, '0')}"

            // Handle payload pseudo-opcodes safely
            if (codeUnit == 0x0100 || codeUnit == 0x0200 || codeUnit == 0x0300) {
                val payloadUnits = when (codeUnit) {
                    0x0100 -> 2 + (if (pc + 1 < units.size) (units[pc + 1].toInt() and 0xFFFF) * 2 else 0)
                    0x0200 -> 4 + (if (pc + 1 < units.size) (units[pc + 1].toInt() and 0xFFFF) * 4 else 0)
                    else -> {
                        val width = if (pc + 1 < units.size) units[pc + 1].toInt() and 0xFFFF else 1
                        val size = if (pc + 3 < units.size) (units[pc + 2].toInt() and 0xFFFF) or ((units[pc + 3].toInt() and 0xFFFF) shl 16) else 0
                        4 + ((size * width + 1) / 2)
                    }
                }
                list.add(
                    SmaliInstruction(
                        lineIndex = lineIdx++,
                        addressHex = addr,
                        opcode = ".array/switch-data",
                        operands = "$payloadUnits units",
                        rawLine = "# $addr: data-payload ($payloadUnits units)",
                        comment = "data payload"
                    )
                )
                pc += maxOf(1, payloadUnits)
                continue
            }

            val decoded = decodeInstruction(units, pc, opcode, codeUnit)
            val rawLine = if (decoded.operands.isNotEmpty()) {
                "${decoded.opcode} ${decoded.operands}"
            } else {
                decoded.opcode
            }
            val commentSuffix = if (decoded.comment.isNotEmpty()) " # ${decoded.comment}" else ""

            list.add(
                SmaliInstruction(
                    lineIndex = lineIdx++,
                    addressHex = addr,
                    opcode = decoded.opcode,
                    operands = decoded.operands,
                    rawLine = "$rawLine$commentSuffix",
                    comment = decoded.comment
                )
            )
            pc += maxOf(1, decoded.sizeUnits)
        }
        return list
    }

    private data class DecodedInsn(
        val opcode: String,
        val operands: String,
        val sizeUnits: Int,
        val comment: String = ""
    )

    private fun decodeInstruction(units: ShortArray, pc: Int, op: Int, unit0: Int): DecodedInsn {
        val hi = (unit0 ushr 8) and 0xFF
        val vA4 = hi and 0x0F
        val vB4 = (hi ushr 4) and 0x0F
        fun u1(offset: Int): Int = if (pc + offset < units.size) units[pc + offset].toInt() and 0xFFFF else 0
        fun s1(offset: Int): Int = if (pc + offset < units.size) units[pc + offset].toInt() else 0
        fun u32(offset: Int): Int = u1(offset) or (u1(offset + 1) shl 16)

        return when (op) {
            0x00 -> DecodedInsn("nop", "", 1)
            0x01 -> DecodedInsn("move", "v$vA4, v$vB4", 1)
            0x02 -> DecodedInsn("move/from16", "v$hi, v${u1(1)}", 2)
            0x04 -> DecodedInsn("move-wide", "v$vA4, v$vB4", 1)
            0x07 -> DecodedInsn("move-object", "v$vA4, v$vB4", 1)
            0x08 -> DecodedInsn("move-object/from16", "v$hi, v${u1(1)}", 2)
            0x0A -> DecodedInsn("move-result", "v$hi", 1)
            0x0B -> DecodedInsn("move-result-wide", "v$hi", 1)
            0x0C -> DecodedInsn("move-result-object", "v$hi", 1)
            0x0D -> DecodedInsn("move-exception", "v$hi", 1)
            0x0E -> DecodedInsn("return-void", "", 1)
            0x0F -> DecodedInsn("return", "v$hi", 1)
            0x10 -> DecodedInsn("return-wide", "v$hi", 1)
            0x11 -> DecodedInsn("return-object", "v$hi", 1)
            0x12 -> {
                val lit = (vB4 shl 28) shr 28
                DecodedInsn("const/4", "v$vA4, $lit", 1, "0x${lit.toString(16)}")
            }
            0x13 -> DecodedInsn("const/16", "v$hi, ${s1(1)}", 2)
            0x14 -> DecodedInsn("const", "v$hi, ${u32(1)}", 3)
            0x15 -> DecodedInsn("const/high16", "v$hi, 0x${(u1(1) shl 16).toUInt().toString(16)}", 2)
            0x16 -> DecodedInsn("const-wide/16", "v$hi, ${s1(1)}", 2)
            0x1A -> {
                val strIdx = u1(1)
                val strVal = getString(strIdx).replace("\n", "\\n").take(48)
                DecodedInsn("const-string", "v$hi, \"$strVal\"", 2, "string@$strIdx")
            }
            0x1B -> {
                val strIdx = u32(1)
                val strVal = getString(strIdx).replace("\n", "\\n").take(48)
                DecodedInsn("const-string/jumbo", "v$hi, \"$strVal\"", 3, "string@$strIdx")
            }
            0x1C -> DecodedInsn("const-class", "v$hi, ${getType(u1(1))}", 2)
            0x1D -> DecodedInsn("monitor-enter", "v$hi", 1)
            0x1E -> DecodedInsn("monitor-exit", "v$hi", 1)
            0x1F -> DecodedInsn("check-cast", "v$hi, ${getType(u1(1))}", 2)
            0x20 -> DecodedInsn("instance-of", "v$vA4, v$vB4, ${getType(u1(1))}", 2)
            0x21 -> DecodedInsn("array-length", "v$vA4, v$vB4", 1)
            0x22 -> DecodedInsn("new-instance", "v$hi, ${getType(u1(1))}", 2)
            0x23 -> DecodedInsn("new-array", "v$vA4, v$vB4, ${getType(u1(1))}", 2)
            0x27 -> DecodedInsn("throw", "v$hi", 1)
            0x28 -> DecodedInsn("goto", "+${hi.toByte()}", 1)
            0x29 -> DecodedInsn("goto/16", "+${s1(1)}", 2)
            0x2A -> DecodedInsn("goto/32", "+${u32(1)}", 3)
            0x2B, 0x2C -> DecodedInsn(if (op == 0x2B) "packed-switch" else "sparse-switch", "v$hi, +${u32(1)}", 3)
            in 0x2D..0x31 -> {
                val w1 = u1(1)
                DecodedInsn("cmp-op", "v$hi, v${w1 and 0xFF}, v${(w1 ushr 8) and 0xFF}", 2)
            }
            in 0x32..0x37 -> {
                val names = arrayOf("if-eq", "if-ne", "if-lt", "if-ge", "if-gt", "if-le")
                DecodedInsn(names[op - 0x32], "v$vA4, v$vB4, :cond_${pc + s1(1)}", 2)
            }
            in 0x38..0x3D -> {
                val names = arrayOf("if-eqz", "if-nez", "if-ltz", "if-gez", "if-gtz", "if-lez")
                DecodedInsn(names[op - 0x38], "v$hi, :cond_${pc + s1(1)}", 2)
            }
            in 0x44..0x51 -> {
                val w1 = u1(1)
                val name = if (op <= 0x4A) "aget" else "aput"
                DecodedInsn(name, "v$hi, v${w1 and 0xFF}[v${(w1 ushr 8) and 0xFF}]", 2)
            }
            in 0x52..0x5F -> {
                val opName = when (op) {
                    0x52 -> "iget"
                    0x54 -> "iget-object"
                    0x55 -> "iget-boolean"
                    0x59 -> "iput"
                    0x5B -> "iput-object"
                    0x5C -> "iput-boolean"
                    else -> if (op < 0x59) "iget-op" else "iput-op"
                }
                DecodedInsn(opName, "v$vA4, v$vB4, ${getFieldLabel(u1(1))}", 2)
            }
            in 0x60..0x6D -> {
                val opName = when (op) {
                    0x60 -> "sget"
                    0x62 -> "sget-object"
                    0x63 -> "sget-boolean"
                    0x67 -> "sput"
                    0x69 -> "sput-object"
                    0x6A -> "sput-boolean"
                    else -> if (op < 0x67) "sget-op" else "sput-op"
                }
                DecodedInsn(opName, "v$hi, ${getFieldLabel(u1(1))}", 2)
            }
            in 0x6E..0x72 -> {
                val names = arrayOf("invoke-virtual", "invoke-super", "invoke-direct", "invoke-static", "invoke-interface")
                val regCount = (hi ushr 4) and 0x0F
                val argG = hi and 0x0F
                val methodIdx = u1(1)
                val regsWord = u1(2)
                val regs = buildInvokeRegs35c(regCount, regsWord, argG)
                DecodedInsn(names[op - 0x6E], "{${regs.joinToString(", ")}}, ${getMethodFullLabel(methodIdx)}", 3)
            }
            in 0x74..0x78 -> {
                val names = arrayOf("invoke-virtual/range", "invoke-super/range", "invoke-direct/range", "invoke-static/range", "invoke-interface/range")
                val regCount = hi
                val methodIdx = u1(1)
                val startReg = u1(2)
                val endReg = startReg + maxOf(0, regCount - 1)
                DecodedInsn(names[op - 0x74], "{v$startReg .. v$endReg}, ${getMethodFullLabel(methodIdx)}", 3)
            }
            in 0x90..0xAF -> {
                val w1 = u1(1)
                val opName = when (op) {
                    0x90 -> "add-int"
                    0x91 -> "sub-int"
                    0x92 -> "mul-int"
                    0x93 -> "div-int"
                    else -> "binop-0x${op.toString(16)}"
                }
                DecodedInsn(opName, "v$hi, v${w1 and 0xFF}, v${(w1 ushr 8) and 0xFF}", 2)
            }
            in 0xB0..0xCF -> {
                val opName = when (op) {
                    0xB0 -> "add-int/2addr"
                    0xB1 -> "sub-int/2addr"
                    0xB2 -> "mul-int/2addr"
                    else -> "binop/2addr-0x${op.toString(16)}"
                }
                DecodedInsn(opName, "v$vA4, v$vB4", 1)
            }
            in 0xD0..0xD7 -> {
                val opName = when (op) {
                    0xD0 -> "add-int/lit16"
                    0xD1 -> "rsub-int"
                    0xD2 -> "mul-int/lit16"
                    else -> "lit16-0x${op.toString(16)}"
                }
                DecodedInsn(opName, "v$vA4, v$vB4, ${s1(1)}", 2)
            }
            in 0xD8..0xE2 -> {
                val w1 = u1(1)
                val opName = if (op == 0xD8) "add-int/lit8" else "lit8-0x${op.toString(16)}"
                DecodedInsn(opName, "v$hi, v${w1 and 0xFF}, ${(w1 ushr 8).toByte()}", 2)
            }
            0x24, 0x25, 0x26 -> DecodedInsn("array/fill-op", "v$hi, data@${u1(1)}", 3)
            0xFA, 0xFB -> DecodedInsn("invoke-polymorphic", "method@${u1(1)}", 4)
            0xFC, 0xFD -> DecodedInsn("invoke-custom", "callsite@${u1(1)}", 3)
            else -> DecodedInsn("op_0x${op.toString(16).padStart(2, '0')}", "v$hi", 1)
        }
    }

    private fun buildInvokeRegs35c(count: Int, word: Int, g: Int): List<String> {
        val all = listOf(
            word and 0x0F,
            (word ushr 4) and 0x0F,
            (word ushr 8) and 0x0F,
            (word ushr 12) and 0x0F,
            g
        )
        return all.take(minOf(count, 5)).map { "v$it" }
    }

    private fun getString(idx: Int): String {
        if (idx < 0 || idx >= stringIdsSize) return ""
        return stringCache.getOrPut(idx) {
            val dataOff = readInt(stringIdsOff + idx * 4)
            if (dataOff <= 0 || dataOff >= bytes.size) return@getOrPut ""
            val reader = UlebReader(dataOff)
            reader.readUleb128() // utf16 size
            val start = reader.pos
            var end = start
            while (end < bytes.size && bytes[end] != 0.toByte()) end++
            String(bytes, start, end - start, StandardCharsets.UTF_8)
        }
    }

    private fun getType(idx: Int): String {
        if (idx < 0 || idx >= typeIdsSize) return "Ljava/lang/Object;"
        return typeCache.getOrPut(idx) {
            val strIdx = readInt(typeIdsOff + idx * 4)
            getString(strIdx).ifEmpty { "Ljava/lang/Object;" }
        }
    }

    private fun getFieldLabel(idx: Int): String {
        if (idx < 0 || idx >= fieldIdsSize) return "field@$idx"
        val off = fieldIdsOff + idx * 8
        if (off + 8 > bytes.size) return "field@$idx"
        val cls = getType(readUShort(off))
        val type = getType(readUShort(off + 2))
        val name = getString(readInt(off + 4))
        return "$cls->$name:$type"
    }

    private fun getMethodSignature(idx: Int): Triple<String, String, List<String>> {
        if (idx < 0 || idx >= methodIdsSize) return Triple("method_$idx", "V", emptyList())
        val off = methodIdsOff + idx * 8
        if (off + 8 > bytes.size) return Triple("method_$idx", "V", emptyList())
        val protoIdx = readUShort(off + 2)
        val name = getString(readInt(off + 4)).ifEmpty { "method_$idx" }

        val protoOff = protoIdsOff + protoIdx * 12
        if (protoIdx < 0 || protoIdx >= protoIdsSize || protoOff + 12 > bytes.size) {
            return Triple(name, "V", emptyList())
        }
        val returnType = getType(readInt(protoOff + 4))
        val paramsOff = readInt(protoOff + 8)
        val params = if (paramsOff > 0 && paramsOff + 4 <= bytes.size) {
            val paramCount = readInt(paramsOff)
            List(minOf(paramCount, 24)) { p ->
                val pOff = paramsOff + 4 + p * 2
                if (pOff + 2 <= bytes.size) getType(readUShort(pOff)) else "Ljava/lang/Object;"
            }
        } else {
            emptyList()
        }
        return Triple(name, returnType, params)
    }

    private fun getMethodFullLabel(idx: Int): String {
        if (idx < 0 || idx >= methodIdsSize) return "method@$idx"
        val off = methodIdsOff + idx * 8
        if (off + 8 > bytes.size) return "method@$idx"
        val cls = getType(readUShort(off))
        val (name, ret, params) = getMethodSignature(idx)
        return "$cls->$name(${params.joinToString("")})$ret"
    }

    private fun formatAccessFlags(flags: Int): String = buildList {
        if (flags and 0x0001 != 0) add("public")
        if (flags and 0x0002 != 0) add("private")
        if (flags and 0x0004 != 0) add("protected")
        if (flags and 0x0008 != 0) add("static")
        if (flags and 0x0010 != 0) add("final")
        if (flags and 0x10000 != 0) add("constructor")
    }.joinToString(" ")

    private fun readInt(offset: Int): Int {
        if (offset < 0 || offset + 4 > bytes.size) return 0
        return buf.getInt(offset)
    }

    private fun readShort(offset: Int): Short {
        if (offset < 0 || offset + 2 > bytes.size) return 0
        return buf.getShort(offset)
    }

    private fun readUShort(offset: Int): Int = readShort(offset).toInt() and 0xFFFF

    private inner class UlebReader(var pos: Int) {
        fun readUleb128(): Int {
            var result = 0
            var shift = 0
            while (pos < bytes.size) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            return result
        }
    }
}
