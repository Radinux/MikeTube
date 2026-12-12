package android.util

/** Le XML d'Android : kXML, la même bibliothèque qu'Android embarque. */
object Xml {
    fun newPullParser(): org.xmlpull.v1.XmlPullParser = org.kxml2.io.KXmlParser()
    fun newSerializer(): org.xmlpull.v1.XmlSerializer = org.kxml2.io.KXmlSerializer()
}
