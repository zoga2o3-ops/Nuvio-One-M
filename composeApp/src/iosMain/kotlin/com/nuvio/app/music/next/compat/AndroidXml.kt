package android.util

import org.xmlpull.v1.SimpleXmlPullParser
import org.xmlpull.v1.XmlPullParser

object Xml {
    fun newPullParser(): XmlPullParser = SimpleXmlPullParser()
    fun newSerializer(): Any = Any()
}
