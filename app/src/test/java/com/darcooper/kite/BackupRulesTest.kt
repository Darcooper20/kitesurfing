package com.darcooper.kite

import com.darcooper.kite.data.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Android backs up an app's files by itself, up to 25 MB, and nothing at all beyond that. The map's tiles alone can be
 * more, so the rules must name what matters and only that.
 */
class BackupRulesTest {
    private fun root(name: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/$name")).documentElement
    private fun included(e: Element) = e.getElementsByTagName("include").let { l -> List(l.length) { l.item(it) as Element } }
        .onEach { assertEquals("file", it.getAttribute("domain")) }.map { it.getAttribute("path") }.toSet()

    @Test fun `Android 12 and later back up what the user entered and nothing else`() {
        val r = root("data_extraction_rules.xml")
        for (part in listOf("cloud-backup", "device-transfer")) assertEquals(part, Store.BACKED_UP, included(r.getElementsByTagName(part).item(0) as Element))
    }

    @Test fun `so do older versions`() = assertEquals(Store.BACKED_UP, included(root("backup_rules.xml")))

    @Test fun `the app points Android to both`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertTrue(m.contains("android:fullBackupContent=\"@xml/backup_rules\"")); assertTrue(m.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
    }

    @Test fun `sessions, kites, spots, markers, stars and settings are in it, a running session is not`() =
        assertEquals(setOf("spots_user.json", "spots_osm.json", "markers.json", "kites.json", "sessions.json", "favourites.json", "settings.json"), Store.BACKED_UP)
}
