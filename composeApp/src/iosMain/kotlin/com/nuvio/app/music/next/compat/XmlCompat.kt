package org.xmlpull.v1

import com.nuvio.app.music.next.compat.HideFromSwift

import java.io.StringReader

@HideFromSwift
interface XmlPullParser {
    fun setFeature(name: String, state: Boolean)
    fun setInput(reader: Any?)
    val eventType: Int
    val name: String?
    val text: String?
    fun next(): Int
    fun nextText(): String
    fun getAttributeValue(namespace: String?, name: String): String?
    fun getAttributeValue(index: Int): String?
    fun getAttributeCount(): Int

    companion object {
        const val START_DOCUMENT = 0
        const val END_DOCUMENT = 1
        const val START_TAG = 2
        const val END_TAG = 3
        const val TEXT = 4
        const val FEATURE_PROCESS_NAMESPACES = "http://xmlpull.org/v1/doc/features.html#process-namespaces"
    }
}

internal class SimpleXmlPullParser : XmlPullParser {
    private class Token(val type: Int, val tagName: String, val text: String, val selfClosing: Boolean = false)

    private val tokens = ArrayList<Token>()
    private var index = 0
    private var pendingEnd: Token? = null
    @Suppress("unused") private var attributes: Map<String, String> = emptyMap()

    override fun setFeature(name: String, state: Boolean) {}
    override fun setInput(reader: Any?) {
        val text = when (reader) {
            is StringReader -> reader.readAll()
            is java.io.BufferedReader -> reader.readText()
            is String -> reader
            else -> reader?.toString().orEmpty()
        }
        tokens.clear()
        parse(text)
        index = -1
        pendingEnd = null
        currentEvent = XmlPullParser.START_DOCUMENT
        currentName = null
        currentText = null
    }

    private var currentEvent: Int = XmlPullParser.START_DOCUMENT
    private var currentName: String? = null
    private var currentText: String? = null
    override val eventType: Int get() = currentEvent
    override val name: String? get() = currentName
    override val text: String? get() = currentText

    private fun parse(xml: String) {
        var i = 0
        while (i < xml.length) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                val t = xml.substring(i).trim()
                if (t.isNotEmpty()) tokens.add(Token(XmlPullParser.TEXT, "", t))
                break
            }
            if (lt > i) {
                val t = xml.substring(i, lt).trim()
                if (t.isNotEmpty()) tokens.add(Token(XmlPullParser.TEXT, "", t))
            }
            if (xml.startsWith("<!--", lt)) {
                val end = xml.indexOf("-->", lt + 4).let { if (it < 0) xml.length else it + 3 }
                i = end
                continue
            }
            if (xml.startsWith("<![CDATA[", lt)) {
                val end = xml.indexOf("]]>", lt + 9).let { if (it < 0) xml.length else it }
                tokens.add(Token(XmlPullParser.TEXT, "", xml.substring(lt + 9, end)))
                i = if (end < xml.length) end + 3 else xml.length
                continue
            }
            val gt = xml.indexOf('>', lt + 1)
            if (gt < 0) break
            val raw = xml.substring(lt + 1, gt).trim()
            i = gt + 1
            if (raw.startsWith("?") || raw.startsWith("!")) continue
            if (raw.startsWith("/")) {
                val n = raw.substring(1).trim().substringAfter(':')
                tokens.add(Token(XmlPullParser.END_TAG, n, ""))
                continue
            }
            val selfClosing = raw.endsWith("/")
            val body = raw.removeSuffix("/").trim()
            val space = body.indexOfFirst { it.isWhitespace() }
            val name = (if (space >= 0) body.substring(0, space) else body).substringAfter(':')
            val attrs = if (space >= 0) parseAttrs(body.substring(space + 1)) else emptyMap()
            tokens.add(Token(XmlPullParser.START_TAG, name, "", selfClosing))
        }
    }

    private fun parseAttrs(raw: String): Map<String, String> {
        val out = HashMap<String, String>()
        val re = Regex("([^=\\s]+)\\s*=\\s*\"([^\"]*)\"|([^=\\s]+)\\s*=\\s*'([^']*)'")
        for (m in re.findAll(raw)) {
            val key = m.groupValues[1].ifEmpty { m.groupValues[3] }.substringAfter(':')
            val value = m.groupValues[2].ifEmpty { m.groupValues[4] }
            out[key] = value
        }
        return out
    }

    override fun next(): Int {
        val pending = pendingEnd
        if (pending != null) {
            pendingEnd = null
            currentEvent = XmlPullParser.END_TAG
            currentName = pending.tagName
            currentText = null
            attributes = emptyMap()
            return currentEvent
        }
        index++
        if (index >= tokens.size) {
            currentEvent = XmlPullParser.END_DOCUMENT
            currentName = null
            currentText = null
            attributes = emptyMap()
            return currentEvent
        }
        val token = tokens[index]
        currentEvent = token.type
        currentName = token.tagName
        currentText = token.text
        attributes = if (token.type == XmlPullParser.START_TAG) parseAttrs("") else emptyMap()
        if (token.type == XmlPullParser.START_TAG && token.selfClosing) {
            pendingEnd = token
        }
        return currentEvent
    }

    override fun nextText(): String {
        if (currentEvent != XmlPullParser.START_TAG) return ""
        val out = StringBuilder()
        while (true) {
            val event = next()
            when (event) {
                XmlPullParser.TEXT -> out.append(currentText.orEmpty())
                XmlPullParser.END_TAG -> return out.toString()
                XmlPullParser.END_DOCUMENT -> return out.toString()
            }
        }
    }

    override fun getAttributeValue(namespace: String?, name: String): String? = null
    override fun getAttributeValue(index: Int): String? = null
    override fun getAttributeCount(): Int = 0
}

