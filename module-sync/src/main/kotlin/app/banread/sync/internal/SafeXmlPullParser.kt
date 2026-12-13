package app.banread.sync.internal

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

internal object SafeXmlPullParser {

    fun newSafeXmlParser(): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        }
        return factory.newPullParser().apply {
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        }
    }

    fun extractElementTexts(xml: String, targetLocalName: String): List<String> {
        if (xml.isBlank()) return emptyList()
        val parser = newSafeXmlParser()
        parser.setInput(StringReader(xml))
        val results = mutableListOf<String>()
        var openTagDepth = 0
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.END_DOCUMENT -> {
                    if (openTagDepth != 0) {
                        throw XmlPullParserException("Unexpected end of XML document with $openTagDepth unclosed element(s)")
                    }
                    break
                }
                XmlPullParser.DOCDECL -> throw XmlPullParserException("XML DOCTYPE/DTD declarations are disallowed")
                XmlPullParser.ENTITY_REF -> {
                    if (parser.text == null) {
                        throw XmlPullParserException("Unresolved XML entity reference: ${parser.name}")
                    }
                }
                XmlPullParser.START_TAG -> {
                    val localName = parser.name.orEmpty().substringAfter(':')
                    if (localName == targetLocalName) {
                        results += readElementText(parser)
                    } else {
                        openTagDepth++
                    }
                }
                XmlPullParser.END_TAG -> openTagDepth--
                else -> Unit
            }
        }
        return results
    }

    private fun readElementText(parser: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (parser.nextToken()) {
                XmlPullParser.END_DOCUMENT -> throw XmlPullParserException("Unexpected end of XML document")
                XmlPullParser.DOCDECL -> throw XmlPullParserException("XML DOCTYPE/DTD declarations are disallowed")
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(parser.text.orEmpty())
                XmlPullParser.ENTITY_REF -> {
                    val resolved = parser.text
                        ?: throw XmlPullParserException("Unresolved XML entity reference: ${parser.name}")
                    sb.append(resolved)
                }
                else -> Unit
            }
        }
        return sb.toString().trim()
    }
}
