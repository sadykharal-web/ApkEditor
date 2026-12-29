package com.example.engine

import com.example.model.ApkManifestSummary
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Decodes Android Binary XML (AXML) chunks (RES_XML_TYPE = 0x0003) into readable indented XML,
 * and falls back cleanly if the input is already plain-text UTF-8 XML.
 */
object BinaryXmlDecoder {

    private const val CHUNK_AXML_FILE = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_RESOURCE_MAP = 0x0180
    private const val CHUNK_START_NAMESPACE = 0x0100
    private const val CHUNK_END_NAMESPACE = 0x0101
    private const val CHUNK_START_TAG = 0x0102
    private const val CHUNK_END_TAG = 0x0103
    private const val CHUNK_TEXT = 0x0104

    internal val COMMON_ANDROID_ATTRS = mapOf(
        0x01010000 to "theme",
        0x01010001 to "label",
        0x01010002 to "icon",
        0x01010003 to "name",
        0x01010006 to "permission",
        0x01010009 to "protectionLevel",
        0x0101000b to "sharedUserId",
        0x0101000e to "enabled",
        0x0101000f to "debuggable",
        0x01010010 to "exported",
        0x01010011 to "process",
        0x01010012 to "taskAffinity",
        0x01010016 to "stateNotNeeded",
        0x01010018 to "authorities",
        0x0101001a to "initOrder",
        0x0101001b to "grantUriPermissions",
        0x0101001c to "priority",
        0x0101001d to "launchMode",
        0x0101001e to "screenOrientation",
        0x0101001f to "configChanges",
        0x01010024 to "value",
        0x01010025 to "resource",
        0x01010027 to "scheme",
        0x01010028 to "host",
        0x0101002a to "path",
        0x0101020c to "minSdkVersion",
        0x0101021b to "versionCode",
        0x0101021c to "versionName",
        0x0101022b to "windowSoftInputMode",
        0x01010270 to "targetSdkVersion",
        0x01010271 to "maxSdkVersion",
        0x01010280 to "allowBackup",
        0x0101028e to "required",
        0x010102b7 to "installLocation",
        0x010102d3 to "hardwareAccelerated",
        0x0101035a to "largeHeap",
        0x010103af to "supportsRtl",
        0x010104ea to "extractNativeLibs",
        0x010104eb to "fullBackupContent",
        0x010104ec to "usesCleartextTraffic",
        0x01010505 to "directBootAware",
        0x01010527 to "networkSecurityConfig",
        0x0101052c to "roundIcon",
        0x01010572 to "compileSdkVersion",
        0x01010573 to "compileSdkVersionCodename",
        0x0101057a to "appComponentFactory",
        0x01010603 to "requestLegacyExternalStorage",
        0x0101063e to "dataExtractionRules"
    )

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    private val runtimeAttrById: Map<Int, String> by lazy {
        val map = HashMap<Int, String>()
        runCatching {
            for (field in android.R.attr::class.java.fields) {
                if (field.type == Int::class.javaPrimitiveType) {
                    val value = field.getInt(null)
                    if (value in 0x01010000..0x0101FFFF) {
                        map.putIfAbsent(value, field.name)
                    }
                }
            }
        }
        COMMON_ANDROID_ATTRS.forEach { (id, name) -> map.putIfAbsent(id, name) }
        map
    }

    internal val runtimeAttrByName: Map<String, Int> by lazy {
        val map = HashMap<String, Int>()
        runCatching {
            for (field in android.R.attr::class.java.fields) {
                if (field.type == Int::class.javaPrimitiveType) {
                    val value = field.getInt(null)
                    if (value in 0x01010000..0x0101FFFF) {
                        map.putIfAbsent(field.name, value)
                    }
                }
            }
        }
        COMMON_ANDROID_ATTRS.forEach { (id, name) -> map.putIfAbsent(name, id) }
        map
    }

    internal fun lookupAttrNameById(resId: Int): String? = runtimeAttrById[resId]

    fun decode(bytes: ByteArray): String {
        if (bytes.size < 8) return String(bytes, StandardCharsets.UTF_8)

        val trimmedPreview = String(bytes, 0, minOf(bytes.size, 64), StandardCharsets.UTF_8).trimStart()
        if (trimmedPreview.startsWith("<?xml") || trimmedPreview.startsWith("<")) {
            return String(bytes, StandardCharsets.UTF_8)
        }

        return try {
            decodeBinaryXml(bytes)
        } catch (e: Exception) {
            "<!-- Binary XML decode fallback (${e.message ?: "malformed chunk"}) -->\n" +
                String(bytes, StandardCharsets.UTF_8)
                    .filter { it == '\n' || it == '\r' || it == '\t' || it in ' '..'~' }
        }
    }

    private fun decodeBinaryXml(bytes: ByteArray): String {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.short.toInt() and 0xFFFF
        val headerSize = buf.short.toInt() and 0xFFFF
        val fileSize = buf.int

        if (fileType != CHUNK_AXML_FILE) {
            return String(bytes, StandardCharsets.UTF_8)
        }

        buf.position(headerSize)

        var strings: List<String> = emptyList()
        var resourceIds: IntArray = IntArray(0)
        val namespaces = linkedMapOf<String, String>() // uri -> prefix
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")

        var indent = 0
        val pendingNamespaces = mutableListOf<Pair<String, String>>()
        var isFirstStartTag = true

        while (buf.position() + 8 <= minOf(bytes.size, fileSize)) {
            val chunkStart = buf.position()
            val chunkType = buf.short.toInt() and 0xFFFF
            val chunkHeaderSize = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int

            if (chunkSize < 8 || chunkStart + chunkSize > bytes.size) break

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    strings = parseStringPool(bytes, chunkStart)
                }

                CHUNK_RESOURCE_MAP -> {
                    val count = (chunkSize - chunkHeaderSize) / 4
                    buf.position(chunkStart + chunkHeaderSize)
                    resourceIds = IntArray(count) { buf.int }
                }

                CHUNK_START_NAMESPACE -> {
                    buf.position(chunkStart + chunkHeaderSize)
                    val prefixIdx = buf.int
                    val uriIdx = buf.int
                    val prefix = strings.getOrNull(prefixIdx).orEmpty()
                    val uri = strings.getOrNull(uriIdx).orEmpty()
                    if (uri.isNotEmpty() && prefix.isNotEmpty()) {
                        namespaces[uri] = prefix
                        pendingNamespaces.add(prefix to uri)
                    }
                }

                CHUNK_END_NAMESPACE -> {
                    // Handled structurally via tag nesting
                }

                CHUNK_START_TAG -> {
                    buf.position(chunkStart + chunkHeaderSize)
                    val nsIdx = buf.int
                    val nameIdx = buf.int
                    val attrStart = buf.short.toInt() and 0xFFFF
                    val attrSize = buf.short.toInt() and 0xFFFF
                    val attrCount = buf.short.toInt() and 0xFFFF
                    buf.short // idIndex
                    buf.short // classIndex
                    buf.short // styleIndex

                    val tagName = strings.getOrNull(nameIdx)?.ifBlank { "tag" } ?: "tag"
                    val nsUri = if (nsIdx >= 0) strings.getOrNull(nsIdx) else null
                    val nsPrefix = if (nsUri != null) namespaces[nsUri] else null
                    val fullTag = if (!nsPrefix.isNullOrEmpty()) "$nsPrefix:$tagName" else tagName

                    sb.append("    ".repeat(indent)).append("<").append(fullTag)

                    if (isFirstStartTag && !namespaces.containsKey(ANDROID_NS)) {
                        // Reserve android namespace if attributes reference it without START_NAMESPACE
                        namespaces[ANDROID_NS] = "android"
                        pendingNamespaces.add("android" to ANDROID_NS)
                    }
                    isFirstStartTag = false

                    if (pendingNamespaces.isNotEmpty()) {
                        for ((p, u) in pendingNamespaces) {
                            sb.append("\n").append("    ".repeat(indent + 1))
                                .append("xmlns:").append(p).append("=\"").append(escapeXml(u)).append("\"")
                        }
                        pendingNamespaces.clear()
                    }

                    val attrsBase = chunkStart + chunkHeaderSize + attrStart
                    for (i in 0 until attrCount) {
                        val attrPos = attrsBase + i * maxOf(20, attrSize)
                        if (attrPos + 20 > bytes.size) break
                        buf.position(attrPos)
                        val attrNsIdx = buf.int
                        val attrNameIdx = buf.int
                        val attrRawValIdx = buf.int
                        val typedSize = buf.short.toInt() and 0xFFFF
                        buf.get() // res0
                        val dataType = buf.get().toInt() and 0xFF
                        val data = buf.int

                        val rawName = strings.getOrNull(attrNameIdx).orEmpty()
                        val attrName = if (rawName.isNotEmpty()) {
                            rawName
                        } else if (attrNameIdx in resourceIds.indices) {
                            val resId = resourceIds[attrNameIdx]
                            runtimeAttrById[resId] ?: "attr_${resId.toUInt().toString(16)}"
                        } else {
                            "attr_$i"
                        }

                        val attrNs = if (attrNsIdx >= 0) strings.getOrNull(attrNsIdx) else null
                        val attrPrefix = if (attrNs != null) namespaces[attrNs] else null
                        val qualifiedAttr = if (!attrPrefix.isNullOrEmpty()) "$attrPrefix:$attrName" else attrName

                        val formattedVal = formatTypedValue(
                            dataType = dataType,
                            data = data,
                            rawValIdx = attrRawValIdx,
                            strings = strings,
                            typedSize = typedSize
                        )

                        if (attrCount > 2) {
                            sb.append("\n").append("    ".repeat(indent + 1))
                        } else {
                            sb.append(" ")
                        }
                        sb.append(qualifiedAttr).append("=\"").append(escapeXml(formattedVal)).append("\"")
                    }

                    sb.append(">\n")
                    indent++
                }

                CHUNK_END_TAG -> {
                    indent = maxOf(0, indent - 1)
                    buf.position(chunkStart + chunkHeaderSize)
                    val nsIdx = buf.int
                    val nameIdx = buf.int
                    val tagName = strings.getOrNull(nameIdx)?.ifBlank { "tag" } ?: "tag"
                    val nsUri = if (nsIdx >= 0) strings.getOrNull(nsIdx) else null
                    val nsPrefix = if (nsUri != null) namespaces[nsUri] else null
                    val fullTag = if (!nsPrefix.isNullOrEmpty()) "$nsPrefix:$tagName" else tagName
                    sb.append("    ".repeat(indent)).append("</").append(fullTag).append(">\n")
                }

                CHUNK_TEXT -> {
                    buf.position(chunkStart + chunkHeaderSize)
                    val textIdx = buf.int
                    val text = strings.getOrNull(textIdx)?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        sb.append("    ".repeat(indent)).append(escapeXml(text)).append("\n")
                    }
                }
            }

            buf.position(chunkStart + chunkSize)
        }

        return sb.toString().trimEnd() + "\n"
    }

    private fun parseStringPool(bytes: ByteArray, chunkStart: Int): List<String> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8)
        val stringCount = buf.int
        val styleCount = buf.int
        val flags = buf.int
        val stringsStart = buf.int
        buf.int // stylesStart

        val isUtf8 = (flags and (1 shl 8)) != 0
        val offsets = IntArray(stringCount) { buf.int }
        // Skip style offsets
        buf.position(buf.position() + styleCount * 4)

        val poolDataStart = chunkStart + stringsStart
        val result = ArrayList<String>(stringCount)

        for (i in 0 until stringCount) {
            val pos = poolDataStart + offsets[i]
            if (pos < 0 || pos >= bytes.size) {
                result.add("")
                continue
            }
            if (isUtf8) {
                var p = pos
                // char length (1 or 2 bytes)
                val (_, nextP1) = readLength8(bytes, p)
                p = nextP1
                val (byteLen, nextP2) = readLength8(bytes, p)
                p = nextP2
                val safeLen = minOf(byteLen, maxOf(0, bytes.size - p))
                result.add(String(bytes, p, safeLen, StandardCharsets.UTF_8))
            } else {
                var p = pos
                val (charLen, nextP) = readLength16(bytes, p)
                p = nextP
                val byteLen = minOf(charLen * 2, maxOf(0, bytes.size - p))
                result.add(String(bytes, p, byteLen, StandardCharsets.UTF_16LE))
            }
        }
        return result
    }

    private fun readLength8(bytes: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos >= bytes.size) return 0 to pos
        val first = bytes[pos].toInt() and 0xFF
        return if ((first and 0x80) != 0 && pos + 1 < bytes.size) {
            val second = bytes[pos + 1].toInt() and 0xFF
            (((first and 0x7F) shl 8) or second) to (pos + 2)
        } else {
            first to (pos + 1)
        }
    }

    private fun readLength16(bytes: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos + 1 >= bytes.size) return 0 to pos
        val first = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        return if ((first and 0x8000) != 0 && pos + 3 < bytes.size) {
            val second = (bytes[pos + 2].toInt() and 0xFF) or ((bytes[pos + 3].toInt() and 0xFF) shl 8)
            (((first and 0x7FFF) shl 16) or second) to (pos + 4)
        } else {
            first to (pos + 2)
        }
    }

    private fun formatTypedValue(
        dataType: Int,
        data: Int,
        rawValIdx: Int,
        strings: List<String>,
        @Suppress("UNUSED_PARAMETER") typedSize: Int
    ): String {
        if (dataType == 0x01) {
            return if (data == 0) "@null" else "@0x${data.toUInt().toString(16).padStart(8, '0')}"
        }
        if (dataType == 0x02) {
            return "?0x${data.toUInt().toString(16).padStart(8, '0')}"
        }
        if (rawValIdx >= 0 && rawValIdx < strings.size) {
            return strings[rawValIdx]
        }
        return when (dataType) {
            0x03 -> strings.getOrNull(data).orEmpty() // TYPE_STRING
            0x04 -> java.lang.Float.intBitsToFloat(data).toString() // TYPE_FLOAT
            0x05 -> decodeDimension(data) // TYPE_DIMENSION
            0x06 -> "${decodeComplexFloat(data) * 100f}%" // TYPE_FRACTION
            0x10 -> data.toString() // TYPE_INT_DEC
            0x11 -> "0x${data.toUInt().toString(16)}" // TYPE_INT_HEX
            0x12 -> (data != 0).toString() // TYPE_INT_BOOLEAN
            in 0x1C..0x1F -> "#${data.toUInt().toString(16).padStart(8, '0').uppercase()}"
            else -> "0x${data.toUInt().toString(16)}"
        }
    }

    private fun decodeComplexFloat(data: Int): Float {
        val mantissa = (data shr 8).toFloat()
        return when ((data shr 4) and 0x3) {
            0 -> mantissa / 256f
            1 -> mantissa / 32768f
            2 -> mantissa / 8388608f
            else -> mantissa / 2147483648f
        }
    }

    private fun decodeDimension(data: Int): String {
        val units = arrayOf("px", "dp", "sp", "pt", "in", "mm")
        val unitIdx = data and 0x0F
        val unit = units.getOrElse(unitIdx) { "dp" }
        val value = decodeComplexFloat(data)
        val asInt = value.toInt()
        val formatted = if (value == asInt.toFloat()) asInt.toString() else value.toString()
        return "$formatted$unit"
    }

    private fun escapeXml(input: String): String {
        val filtered = buildString(input.length) {
            for (ch in input) {
                val code = ch.code
                if (code == 0x9 || code == 0xA || code == 0xD || code >= 0x20) {
                    when (ch) {
                        '&' -> append("&amp;")
                        '<' -> append("&lt;")
                        '>' -> append("&gt;")
                        '"' -> append("&quot;")
                        else -> append(ch)
                    }
                }
            }
        }
        return filtered
    }

    fun extractManifestSummary(xml: String): ApkManifestSummary {
        fun attr(pattern: String): String? {
            val regex = Regex(pattern)
            return regex.find(xml)?.groupValues?.getOrNull(1)
        }

        val packageName = attr("""package="([^"]+)"""") ?: "unknown.package"
        val versionName = attr("""android:versionName="([^"]+)"""") ?: "1.0"
        val versionCode = attr("""android:versionCode="([^"]+)"""") ?: "1"
        val minSdk = attr("""android:minSdkVersion="([^"]+)"""") ?: "24"
        val targetSdk = attr("""android:targetSdkVersion="([^"]+)"""") ?: "35"

        val permissions = Regex("""<uses-permission[^>]*android:name="([^"]+)"""")
            .findAll(xml)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

        val activities = Regex("""<activity[^>]*android:name="([^"]+)"""")
            .findAll(xml)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

        val services = Regex("""<service[^>]*android:name="([^"]+)"""")
            .findAll(xml)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

        return ApkManifestSummary(
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            permissions = permissions,
            activities = activities,
            services = services,
            rawXml = xml
        )
    }
}
