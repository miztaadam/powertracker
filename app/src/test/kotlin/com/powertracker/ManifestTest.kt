package com.powertracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser
import org.robolectric.RobolectricTestRunner

/**
 * Guards what the merged manifest promises: an app called Grit with the Grit launcher icon, whose only use of the
 * internet is the cloud backup (1.31), over HTTPS only.
 */
@RunWith(RobolectricTestRunner::class)
class ManifestTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun internetPermissionForCloudBackup_cleartextOff() {
        val permissions = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(permissions.contains(Manifest.permission.INTERNET))

        // The network security config is the app's own, and it allows no plain-text traffic.
        assertEquals(R.xml.network_security_config, context.applicationInfo.networkSecurityConfigResource())
        // Robolectric's NetworkSecurityPolicy says yes to plain text whatever the config, so the config is read here.
        assertEquals(listOf("base-config cleartextTrafficPermitted=false"), configEntries())
    }

    /** Each element inside network_security_config.xml, with its attributes. */
    private fun configEntries(): List<String> {
        val parser = context.resources.getXml(R.xml.network_security_config)
        val entries = mutableListOf<String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.depth == 1) continue
            val attributes = (0 until parser.attributeCount).map { "${parser.getAttributeName(it)}=${parser.getAttributeValue(it)}" }
            entries += (listOf(parser.name) + attributes).joinToString(" ")
        }
        return entries
    }

    @Test
    fun launcherLabelIsGrit() {
        assertEquals("Grit", context.applicationInfo.loadLabel(context.packageManager).toString())
        assertEquals("Grit", context.getString(R.string.app_name))
    }

    @Test
    fun launcherIconsAreTheAdaptiveIcon() {
        val info = context.packageManager.getApplicationInfo(context.packageName, 0)
        assertEquals(R.mipmap.ic_launcher, info.icon)
        assertEquals(R.mipmap.ic_launcher_round, info.roundIconResource())
    }

    private fun android.content.pm.ApplicationInfo.networkSecurityConfigResource(): Int =
        android.content.pm.ApplicationInfo::class.java.getField("networkSecurityConfigRes").getInt(this)

    private fun android.content.pm.ApplicationInfo.roundIconResource(): Int =
        android.content.pm.ApplicationInfo::class.java.getField("roundIconRes").getInt(this)
}
