package com.example.engine

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Compiles human-readable UTF-8 XML back into Android Binary XML (AXML, RES_XML_TYPE = 0x0003)
 * with StringPool (UTF-16LE), ResourceMap (0x0180), Namespace chunks, and properly typed attributes.
 */
object BinaryXmlEncoder {

    private const val CHUNK_AXML_FILE = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_RESOURCE_MAP = 0x0180
    private const val CHUNK_START_NAMESPACE = 0x0100
    private const val CHUNK_END_NAMESPACE = 0x0101
    private const val CHUNK_START_TAG = 0x0102
    private const val CHUNK_END_TAG = 0x0103
    private const val CHUNK_TEXT = 0x0104

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val XMLNS_NS = "http://www.w3.org/2000/xmlns/"

    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_ATTRIBUTE = 0x02
    private const val TYPE_STRING = 0x03
    private const val TYPE_FLOAT = 0x04
    private const val TYPE_DIMENSION = 0x05
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12
    private const val TYPE_COLOR_ARGB8 = 0x1C
    private const val TYPE_COLOR_RGB8 = 0x1D

    private val STRING_ONLY_ATTRS = setOf(
        "name", "package", "versionName", "compileSdkVersionCodename",
        "platformBuildVersionName", "label", "description", "authorities",
        "process", "taskAffinity", "permission", "readPermission",
        "writePermission", "sharedUserId", "backupAgent", "manageSpaceActivity",
        "appComponentFactory", "scheme", "host", "port", "path", "pathPrefix",
        "pathPattern", "mimeType", "parentActivityName", "targetActivity",
        "targetPackage", "requiredSplitTypes", "splitTypes", "split",
        "configForSplit", "coreApp"
    )

    private val INT_ATTRS = setOf(
        "versionCode", "versionCodeMajor", "minSdkVersion", "targetSdkVersion",
        "maxSdkVersion", "compileSdkVersion", "platformBuildVersionCode",
        "installLocation", "launchMode", "screenOrientation", "configChanges",
        "windowSoftInputMode", "protectionLevel", "uiOptions", "reqTouchScreen",
        "glEsVersion", "priority", "initOrder", "order"
    )

    private data class AttrHintKey(
        val tagName: String,
        val nsUri: String?,
        val attrName: String,
        val formattedValue: String
    )

    private data class OriginalHints(
        val attrResByNsAndName: Map<Pair<String?, String>, Int>,
        val attrResByName: Map<String, Int>,
        val attrValues: Map<AttrHintKey, Pair<Int, Int>>
    )

    private data class ParsedAttr(
        val nsUri: String?,
        val name: String,
        val resId: Int,
        val dataType: Int,
        val data: Int,
        val stringValue: String?
    )

    private sealed interface XmlOp {
        data class StartNs(val prefix: String, val uri: String, val line: Int) : XmlOp
        data class EndNs(val prefix: String, val uri: String, val line: Int) : XmlOp
        data class StartTag(
            val nsUri: String?,
            val name: String,
            val attrs: List<ParsedAttr>,
            val line: Int
        ) : XmlOp
        data class EndTag(val nsUri: String?, val name: String, val line: Int) : XmlOp
        data class Text(val content: String, val line: Int) : XmlOp
    }

    /**
     * Encodes [xmlText] into Android Binary XML unless [originalBytes] indicates the entry was
     * originally plain-text UTF-8 XML.
     */
    fun encode(xmlText: String, originalBytes: ByteArray? = null): ByteArray {
        if (originalBytes != null && !isBinaryAxml(originalBytes)) {
            return xmlText.toByteArray(StandardCharsets.UTF_8)
        }

        val cleanXml = xmlText.removePrefix("\uFEFF").trim()
        val hints = if (originalBytes != null && isBinaryAxml(originalBytes)) {
            extractOriginalHints(originalBytes)
        } else {
            OriginalHints(emptyMap(), emptyMap(), emptyMap())
        }

        val doc = parseDom(cleanXml)
        val root = doc.documentElement ?: error("XML has no root element")

        val ops = mutableListOf<XmlOp>()
        var lineCounter = 1
        val activeNs = linkedMapOf<String, String>() // uri -> prefix
        collectOps(root, activeNs, hints, ops) { lineCounter++ }

        // 1. Collect resource-mapped attributes first (indices 0 .. resMap.size - 1)
        val resAttrEntries = linkedMapOf<Pair<Int, String>, Int>()
        val orderedResAttrs = mutableListOf<Pair<Int, String>>()
        for (op in ops) {
            if (op is XmlOp.StartTag) {
                for (attr in op.attrs) {
                    if (attr.resId != 0) {
                        val key = attr.resId to attr.name
                        if (!resAttrEntries.containsKey(key)) {
                            resAttrEntries[key] = -1
                            orderedResAttrs.add(key)
                        }
                    }
                }
            }
        }
        orderedResAttrs.sortWith(compareBy<Pair<Int, String>> { it.first.toUInt() }.thenBy { it.second })

        val stringList = mutableListOf<String>()
        val resourceIds = IntArray(orderedResAttrs.size)
        for ((idx, pair) in orderedResAttrs.withIndex()) {
            resAttrEntries[pair] = idx
            resourceIds[idx] = pair.first
            stringList.add(pair.second)
        }

        // 2. Collect all remaining strings (deduplicated) after the resource map range
        val otherStringIndex = linkedMapOf<String, Int>()
        fun addOtherString(s: String): Int {
            return otherStringIndex.getOrPut(s) {
                val idx = stringList.size
                stringList.add(s)
                idx
            }
        }

        for (op in ops) {
            when (op) {
                is XmlOp.StartNs -> {
                    addOtherString(op.prefix)
                    addOtherString(op.uri)
                }
                is XmlOp.EndNs -> {
                    addOtherString(op.prefix)
                    addOtherString(op.uri)
                }
                is XmlOp.StartTag -> {
                    if (op.nsUri != null) addOtherString(op.nsUri)
                    addOtherString(op.name)
                    for (attr in op.attrs) {
                        if (attr.nsUri != null) addOtherString(attr.nsUri)
                        if (attr.resId == 0) addOtherString(attr.name)
                        if (attr.stringValue != null) addOtherString(attr.stringValue)
                    }
                }
                is XmlOp.EndTag -> {
                    if (op.nsUri != null) addOtherString(op.nsUri)
                    addOtherString(op.name)
                }
                is XmlOp.Text -> addOtherString(op.content)
            }
        }

        fun lookupOther(s: String?): Int = if (s == null) -1 else otherStringIndex[s] ?: -1
        fun lookupAttrName(attr: ParsedAttr): Int {
            return if (attr.resId != 0) {
                resAttrEntries[attr.resId to attr.name] ?: addOtherString(attr.name)
            } else {
                otherStringIndex[attr.name] ?: -1
            }
        }

        // 3. Serialize chunks
        val stringPoolBytes = buildStringPoolChunk(stringList)
        val resourceMapBytes = if (resourceIds.isNotEmpty()) buildResourceMapChunk(resourceIds) else ByteArray(0)
        val bodyOut = ByteArrayOutputStream()

        for (op in ops) {
            when (op) {
                is XmlOp.StartNs -> writeNamespaceChunk(
                    bodyOut,
                    CHUNK_START_NAMESPACE,
                    op.line,
                    lookupOther(op.prefix),
                    lookupOther(op.uri)
                )
                is XmlOp.EndNs -> writeNamespaceChunk(
                    bodyOut,
                    CHUNK_END_NAMESPACE,
                    op.line,
                    lookupOther(op.prefix),
                    lookupOther(op.uri)
                )
                is XmlOp.StartTag -> {
                    val sortedAttrs = op.attrs.sortedWith(
                        compareBy<ParsedAttr> { it.resId == 0 }
                            .thenBy { it.resId.toUInt() }
                            .thenBy { it.name }
                    )
                    val idIndex = sortedAttrs.indexOfFirst { it.name == "id" && it.nsUri == ANDROID_NS }
                        .let { if (it >= 0) it + 1 else 0 }
                    val classIndex = sortedAttrs.indexOfFirst { it.name == "class" && it.nsUri == null }
                        .let { if (it >= 0) it + 1 else 0 }
                    val styleIndex = sortedAttrs.indexOfFirst { it.name == "style" && it.nsUri == null }
                        .let { if (it >= 0) it + 1 else 0 }

                    val chunkSize = 36 + sortedAttrs.size * 20
                    val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
                    buf.putShort(CHUNK_START_TAG.toShort())
                    buf.putShort(16.toShort())
                    buf.putInt(chunkSize)
                    buf.putInt(op.line)
                    buf.putInt(-1) // comment
                    buf.putInt(lookupOther(op.nsUri))
                    buf.putInt(lookupOther(op.name))
                    buf.putShort(20.toShort()) // attributeStart
                    buf.putShort(20.toShort()) // attributeSize
                    buf.putShort(sortedAttrs.size.toShort())
                    buf.putShort(idIndex.toShort())
                    buf.putShort(classIndex.toShort())
                    buf.putShort(styleIndex.toShort())

                    for (attr in sortedAttrs) {
                        buf.putInt(lookupOther(attr.nsUri))
                        buf.putInt(lookupAttrName(attr))
                        val strIdx = if (attr.dataType == TYPE_STRING && attr.stringValue != null) {
                            lookupOther(attr.stringValue)
                        } else {
                            -1
                        }
                        val dataVal = if (attr.dataType == TYPE_STRING) strIdx else attr.data
                        buf.putInt(strIdx) // rawValueIdx
                        buf.putShort(8.toShort()) // typedValue size
                        buf.put(0.toByte()) // res0
                        buf.put(attr.dataType.toByte())
                        buf.putInt(dataVal)
                    }
                    bodyOut.write(buf.array())
                }
                is XmlOp.EndTag -> {
                    val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                    buf.putShort(CHUNK_END_TAG.toShort())
                    buf.putShort(16.toShort())
                    buf.putInt(24)
                    buf.putInt(op.line)
                    buf.putInt(-1)
                    buf.putInt(lookupOther(op.nsUri))
                    buf.putInt(lookupOther(op.name))
                    bodyOut.write(buf.array())
                }
                is XmlOp.Text -> {
                    val buf = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
                    buf.putShort(CHUNK_TEXT.toShort())
                    buf.putShort(16.toShort())
                    buf.putInt(28)
                    buf.putInt(op.line)
                    buf.putInt(-1)
                    buf.putInt(lookupOther(op.content))
                    buf.putShort(8.toShort())
                    buf.put(0.toByte())
                    buf.put(0.toByte())
                    buf.putInt(0)
                    bodyOut.write(buf.array())
                }
            }
        }

        val bodyBytes = bodyOut.toByteArray()
        val totalSize = 8 + stringPoolBytes.size + resourceMapBytes.size + bodyBytes.size
        val out = ByteArrayOutputStream(totalSize)
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(CHUNK_AXML_FILE.toShort())
        header.putShort(8.toShort())
        header.putInt(totalSize)
        out.write(header.array())
        out.write(stringPoolBytes)
        out.write(resourceMapBytes)
        out.write(bodyBytes)
        return out.toByteArray()
    }

    fun isBinaryAxml(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val type = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        return type == CHUNK_AXML_FILE
    }

    private fun parseDom(xmlText: String): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isIgnoringComments = true
            isCoalescing = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val builder = factory.newDocumentBuilder()
        return builder.parse(ByteArrayInputStream(xmlText.toByteArray(StandardCharsets.UTF_8)))
    }

    private fun collectOps(
        element: Element,
        activeNs: MutableMap<String, String>,
        hints: OriginalHints,
        ops: MutableList<XmlOp>,
        nextLine: () -> Int
    ) {
        val line = nextLine()
        val declaredHere = mutableListOf<Pair<String, String>>()
        val parsedAttrs = mutableListOf<ParsedAttr>()
        var sawAndroidAttrWithoutNs = false

        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val node = attrs.item(i)
            val nodeName = node.nodeName ?: continue
            val value = node.nodeValue ?: ""

            if (nodeName == "xmlns" || nodeName.startsWith("xmlns:") || node.namespaceURI == XMLNS_NS) {
                val prefix = if (nodeName.startsWith("xmlns:")) nodeName.substringAfter("xmlns:") else ""
                if (prefix.isNotEmpty() && value.isNotEmpty() && activeNs[value] != prefix) {
                    declaredHere.add(prefix to value)
                    activeNs[value] = prefix
                }
                continue
            }

            val nsUri = node.namespaceURI?.takeIf { it.isNotEmpty() }
                ?: if (nodeName.startsWith("android:")) ANDROID_NS else null
            val localName = node.localName?.takeIf { it.isNotEmpty() }
                ?: nodeName.substringAfter(':')

            if (nsUri == ANDROID_NS && !activeNs.containsKey(ANDROID_NS)) {
                sawAndroidAttrWithoutNs = true
            }

            val resId = resolveAttrResourceId(nsUri, localName, hints)
            val (dataType, data, strVal) = encodeAttributeValue(
                tagName = element.localName ?: element.tagName.substringAfter(':'),
                nsUri = nsUri,
                attrName = localName,
                rawValue = value,
                hints = hints
            )
            parsedAttrs.add(
                ParsedAttr(
                    nsUri = nsUri,
                    name = localName,
                    resId = resId,
                    dataType = dataType,
                    data = data,
                    stringValue = strVal
                )
            )
        }

        if (sawAndroidAttrWithoutNs && !activeNs.containsKey(ANDROID_NS)) {
            declaredHere.add(0, "android" to ANDROID_NS)
            activeNs[ANDROID_NS] = "android"
        }

        for ((prefix, uri) in declaredHere) {
            ops.add(XmlOp.StartNs(prefix, uri, line))
        }

        val tagNs = element.namespaceURI?.takeIf { it.isNotEmpty() }
        val tagName = element.localName ?: element.tagName.substringAfter(':')
        ops.add(XmlOp.StartTag(tagNs, tagName, parsedAttrs, line))

        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.ELEMENT_NODE -> collectOps(child as Element, activeNs, hints, ops, nextLine)
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val trimmed = child.nodeValue?.trim().orEmpty()
                    if (trimmed.isNotEmpty()) {
                        ops.add(XmlOp.Text(trimmed, nextLine()))
                    }
                }
            }
        }

        val endLine = nextLine()
        ops.add(XmlOp.EndTag(tagNs, tagName, endLine))

        for ((prefix, uri) in declaredHere.asReversed()) {
            ops.add(XmlOp.EndNs(prefix, uri, endLine))
            if (activeNs[uri] == prefix) {
                activeNs.remove(uri)
            }
        }
    }

    private fun resolveAttrResourceId(
        nsUri: String?,
        localName: String,
        hints: OriginalHints
    ): Int {
        if (localName.startsWith("attr_")) {
            val hex = localName.removePrefix("attr_")
            hex.toLongOrNull(16)?.let { return it.toInt() }
        }
        hints.attrResByNsAndName[nsUri to localName]?.let { return it }
        if (nsUri == ANDROID_NS) {
            BinaryXmlDecoder.runtimeAttrByName[localName]?.let { return it }
            hints.attrResByName[localName]?.let { return it }
        }
        return 0
    }

    private fun encodeAttributeValue(
        tagName: String,
        nsUri: String?,
        attrName: String,
        rawValue: String,
        hints: OriginalHints
    ): Triple<Int, Int, String?> {
        if (rawValue == "@null") {
            return Triple(TYPE_REFERENCE, 0, null)
        }
        if (rawValue.startsWith("@0x")) {
            val parsed = rawValue.removePrefix("@0x").toLongOrNull(16)
            if (parsed != null) return Triple(TYPE_REFERENCE, parsed.toInt(), null)
        }
        if (rawValue.startsWith("?0x")) {
            val parsed = rawValue.removePrefix("?0x").toLongOrNull(16)
            if (parsed != null) return Triple(TYPE_ATTRIBUTE, parsed.toInt(), null)
        }

        // Preserve exact original binary typing when value wasn't modified
        hints.attrValues[AttrHintKey(tagName, nsUri, attrName, rawValue)]?.let { (origType, origData) ->
            return if (origType == TYPE_STRING) {
                Triple(TYPE_STRING, 0, rawValue)
            } else {
                Triple(origType, origData, null)
            }
        }

        if (attrName in STRING_ONLY_ATTRS) {
            return Triple(TYPE_STRING, 0, rawValue)
        }

        if (rawValue == "true" || rawValue == "false") {
            return Triple(TYPE_INT_BOOLEAN, if (rawValue == "true") -1 else 0, null)
        }

        if (rawValue.startsWith("#")) {
            val hex = rawValue.substring(1)
            if (hex.length == 8 && hex.all { it.isHexDigit() }) {
                return Triple(TYPE_COLOR_ARGB8, hex.toLong(16).toInt(), null)
            }
            if (hex.length == 6 && hex.all { it.isHexDigit() }) {
                val rgb = (0xFF000000L or hex.toLong(16)).toInt()
                return Triple(TYPE_COLOR_RGB8, rgb, null)
            }
        }

        if (rawValue.startsWith("0x")) {
            val parsed = rawValue.removePrefix("0x").toLongOrNull(16)
            if (parsed != null) {
                return Triple(TYPE_INT_HEX, parsed.toInt(), null)
            }
        }

        val asInt = rawValue.toIntOrNull()
        if (asInt != null && (attrName in INT_ATTRS || !(rawValue.length > 1 && rawValue.startsWith("0")))) {
            return Triple(TYPE_INT_DEC, asInt, null)
        }

        encodeDimension(rawValue)?.let { dimData ->
            return Triple(TYPE_DIMENSION, dimData, null)
        }

        if (attrName == "value") {
            rawValue.toFloatOrNull()?.let { f ->
                return Triple(TYPE_FLOAT, java.lang.Float.floatToRawIntBits(f), null)
            }
        }

        return Triple(TYPE_STRING, 0, rawValue)
    }

    private fun encodeDimension(value: String): Int? {
        val units = mapOf("px" to 0, "dp" to 1, "dip" to 1, "sp" to 2, "pt" to 3, "in" to 4, "mm" to 5)
        val match = Regex("""^(-?\d+(?:\.\d+)?)(px|dp|dip|sp|pt|in|mm)$""").matchEntire(value) ?: return null
        val num = match.groupValues[1].toFloatOrNull() ?: return null
        val unitCode = units[match.groupValues[2]] ?: return null
        val asInt = num.toInt()
        return if (num == asInt.toFloat() && asInt in -8388608..8388607) {
            // Radix 0 (23p0): mantissa = asInt, shifted into bits 8..31
            (asInt shl 8) or (0 shl 4) or unitCode
        } else {
            // Radix 1 (16p7): multiply by 128
            val scaled = (num * 128f).toInt()
            (scaled shl 8) or (1 shl 4) or unitCode
        }
    }

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private fun buildStringPoolChunk(strings: List<String>): ByteArray {
        val offsets = IntArray(strings.size)
        val dataOut = ByteArrayOutputStream()

        for ((index, str) in strings.withIndex()) {
            offsets[index] = dataOut.size()
            val len = str.length
            if (len < 0x8000) {
                dataOut.write(len and 0xFF)
                dataOut.write((len ushr 8) and 0xFF)
            } else {
                val high = 0x8000 or ((len ushr 16) and 0x7FFF)
                val low = len and 0xFFFF
                dataOut.write(high and 0xFF)
                dataOut.write((high ushr 8) and 0xFF)
                dataOut.write(low and 0xFF)
                dataOut.write((low ushr 8) and 0xFF)
            }
            dataOut.write(str.toByteArray(StandardCharsets.UTF_16LE))
            dataOut.write(0)
            dataOut.write(0)
        }

        // Pad string data to 4-byte boundary
        while (dataOut.size() % 4 != 0) {
            dataOut.write(0)
        }

        val strBytes = dataOut.toByteArray()
        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val chunkSize = stringsStart + strBytes.size

        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(CHUNK_STRING_POOL.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(strings.size)
        buf.putInt(0) // styleCount
        buf.putInt(0) // flags = UTF-16LE
        buf.putInt(stringsStart)
        buf.putInt(0) // stylesStart
        for (off in offsets) buf.putInt(off)
        buf.put(strBytes)
        return buf.array()
    }

    private fun buildResourceMapChunk(resourceIds: IntArray): ByteArray {
        val chunkSize = 8 + resourceIds.size * 4
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(CHUNK_RESOURCE_MAP.toShort())
        buf.putShort(8.toShort())
        buf.putInt(chunkSize)
        for (id in resourceIds) buf.putInt(id)
        return buf.array()
    }

    private fun writeNamespaceChunk(
        out: ByteArrayOutputStream,
        type: Int,
        line: Int,
        prefixIdx: Int,
        uriIdx: Int
    ) {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(type.toShort())
        buf.putShort(16.toShort())
        buf.putInt(24)
        buf.putInt(line)
        buf.putInt(-1)
        buf.putInt(prefixIdx)
        buf.putInt(uriIdx)
        out.write(buf.array())
    }

    /**
     * Scans the original binary AXML so unmodified resource IDs and complex types remain 100% lossless.
     */
    private fun extractOriginalHints(bytes: ByteArray): OriginalHints {
        val byNsAndName = HashMap<Pair<String?, String>, Int>()
        val byName = HashMap<String, Int>()
        val attrValues = HashMap<AttrHintKey, Pair<Int, Int>>()

        runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.short // fileType
            val headerSize = buf.short.toInt() and 0xFFFF
            val fileSize = buf.int
            buf.position(headerSize)

            var strings: List<String> = emptyList()
            var resourceIds = IntArray(0)

            while (buf.position() + 8 <= minOf(bytes.size, fileSize)) {
                val chunkStart = buf.position()
                val chunkType = buf.short.toInt() and 0xFFFF
                val chunkHeaderSize = buf.short.toInt() and 0xFFFF
                val chunkSize = buf.int
                if (chunkSize < 8 || chunkStart + chunkSize > bytes.size) break

                when (chunkType) {
                    CHUNK_STRING_POOL -> {
                        strings = parseStringPoolForHints(bytes, chunkStart)
                    }
                    CHUNK_RESOURCE_MAP -> {
                        val count = (chunkSize - chunkHeaderSize) / 4
                        buf.position(chunkStart + chunkHeaderSize)
                        resourceIds = IntArray(count) { buf.int }
                        for (i in 0 until count) {
                            val name = strings.getOrNull(i).orEmpty()
                            if (name.isNotEmpty() && resourceIds[i] != 0) {
                                byName.putIfAbsent(name, resourceIds[i])
                            }
                        }
                    }
                    CHUNK_START_TAG -> {
                        buf.position(chunkStart + chunkHeaderSize)
                        buf.int // nsIdx
                        val nameIdx = buf.int
                        val attrStart = buf.short.toInt() and 0xFFFF
                        val attrSize = buf.short.toInt() and 0xFFFF
                        val attrCount = buf.short.toInt() and 0xFFFF
                        val tagName = strings.getOrNull(nameIdx).orEmpty()

                        val attrsBase = chunkStart + chunkHeaderSize + attrStart
                        for (i in 0 until attrCount) {
                            val attrPos = attrsBase + i * maxOf(20, attrSize)
                            if (attrPos + 20 > bytes.size) break
                            buf.position(attrPos)
                            val attrNsIdx = buf.int
                            val attrNameIdx = buf.int
                            val rawValIdx = buf.int
                            buf.short // typedSize
                            buf.get() // res0
                            val dataType = buf.get().toInt() and 0xFF
                            val data = buf.int

                            val nsUri = if (attrNsIdx >= 0) strings.getOrNull(attrNsIdx) else null
                            val rawAttrName = strings.getOrNull(attrNameIdx).orEmpty()
                            val resId = if (attrNameIdx in resourceIds.indices) resourceIds[attrNameIdx] else 0
                            val resolvedName = rawAttrName.ifEmpty {
                                if (resId != 0) {
                                    BinaryXmlDecoder.COMMON_ANDROID_ATTRS[resId]
                                        ?: "attr_${resId.toUInt().toString(16)}"
                                } else ""
                            }
                            if (resolvedName.isNotEmpty() && resId != 0) {
                                byNsAndName.putIfAbsent(nsUri to resolvedName, resId)
                                byName.putIfAbsent(resolvedName, resId)
                            }
                            if (tagName.isNotEmpty() && resolvedName.isNotEmpty()) {
                                val formatted = when (dataType) {
                                    0x01 -> if (data == 0) "@null" else "@0x${data.toUInt().toString(16).padStart(8, '0')}"
                                    0x02 -> "?0x${data.toUInt().toString(16).padStart(8, '0')}"
                                    else -> if (rawValIdx in strings.indices) strings[rawValIdx] else ""
                                }
                                if (formatted.isNotEmpty()) {
                                    attrValues.putIfAbsent(
                                        AttrHintKey(tagName, nsUri, resolvedName, formatted),
                                        dataType to data
                                    )
                                }
                            }
                        }
                    }
                }
                buf.position(chunkStart + chunkSize)
            }
        }

        return OriginalHints(byNsAndName, byName, attrValues)
    }

    private fun parseStringPoolForHints(bytes: ByteArray, chunkStart: Int): List<String> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8)
        val stringCount = buf.int
        val styleCount = buf.int
        val flags = buf.int
        val stringsStart = buf.int
        buf.int
        val isUtf8 = (flags and (1 shl 8)) != 0
        val offsets = IntArray(stringCount) { buf.int }
        buf.position(buf.position() + styleCount * 4)
        val poolDataStart = chunkStart + stringsStart
        val out = ArrayList<String>(stringCount)
        for (i in 0 until stringCount) {
            val pos = poolDataStart + offsets[i]
            if (pos < 0 || pos >= bytes.size) {
                out.add("")
                continue
            }
            if (isUtf8) {
                val p1 = skipUtf8Len(bytes, pos)
                val (byteLen, p2) = readUtf8Len(bytes, p1)
                val safeLen = minOf(byteLen, maxOf(0, bytes.size - p2))
                out.add(String(bytes, p2, safeLen, StandardCharsets.UTF_8))
            } else {
                val (charLen, p2) = readUtf16Len(bytes, pos)
                val byteLen = minOf(charLen * 2, maxOf(0, bytes.size - p2))
                out.add(String(bytes, p2, byteLen, StandardCharsets.UTF_16LE))
            }
        }
        return out
    }

    private fun skipUtf8Len(bytes: ByteArray, pos: Int): Int {
        if (pos >= bytes.size) return pos
        return if ((bytes[pos].toInt() and 0x80) != 0 && pos + 1 < bytes.size) pos + 2 else pos + 1
    }

    private fun readUtf8Len(bytes: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos >= bytes.size) return 0 to pos
        val first = bytes[pos].toInt() and 0xFF
        return if ((first and 0x80) != 0 && pos + 1 < bytes.size) {
            (((first and 0x7F) shl 8) or (bytes[pos + 1].toInt() and 0xFF)) to (pos + 2)
        } else {
            first to (pos + 1)
        }
    }

    private fun readUtf16Len(bytes: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos + 1 >= bytes.size) return 0 to pos
        val first = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        return if ((first and 0x8000) != 0 && pos + 3 < bytes.size) {
            val second = (bytes[pos + 2].toInt() and 0xFF) or ((bytes[pos + 3].toInt() and 0xFF) shl 8)
            (((first and 0x7FFF) shl 16) or second) to (pos + 4)
        } else {
            first to (pos + 2)
        }
    }
}
