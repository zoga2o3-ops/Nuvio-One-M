package android.util

import com.nuvio.app.music.next.compat.HideFromSwift

import org.xmlpull.v1.SimpleXmlPullParser
import org.xmlpull.v1.XmlPullParser

@HideFromSwift
object Xml {
    fun newPullParser(): XmlPullParser = SimpleXmlPullParser()
    fun newSerializer(): Any = Any()
}
