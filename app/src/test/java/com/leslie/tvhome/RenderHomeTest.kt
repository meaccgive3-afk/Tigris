package com.leslie.tvhome

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class RenderHomeTest {
    @Test
    fun renderHome() = render()

    @Test
    @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi")
    fun renderHomeAr() = render()

    private fun render(screen: String = "home") {
        val out = File(System.getProperty("render.out") ?: "/tmp/render").also { it.mkdirs() }
        Prefs(ApplicationProvider.getApplicationContext()).apply { welcomeCompleted = true; adbAuthorized = true; intro = Prefs.INTRO_OFF }
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(app.filesDir, "wall").apply { mkdirs() }.let { d ->
            javaClass.classLoader!!.getResourceAsStream("sample_wallpaper.jpg")!!.use { i -> File(d, "20261206.jpg").outputStream().use { o -> i.copyTo(o) } }
        }
        val pm = org.robolectric.Shadows.shadowOf(app.packageManager)
        listOf("YouTube", "Netflix", "Prime Video", "Disney+", "Spotify", "Plex", "Twitch", "Files").forEach { label ->
            val pkg = "com.sample." + label.lowercase().filter { it.isLetter() }
            val info = android.content.pm.PackageInfo().apply {
                packageName = pkg
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = pkg; name = label; labelRes = 0; nonLocalizedLabel = label; flags = 0 }
                activities = arrayOf(android.content.pm.ActivityInfo().apply { name = "$pkg.Main"; packageName = pkg; applicationInfo = this@apply.applicationInfo; nonLocalizedLabel = label; exported = true }).also { }
            }
            pm.installPackage(info)
            val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
            pm.addResolveInfoForIntent(i, android.content.pm.ResolveInfo().apply {
                activityInfo = info.activities!![0]; nonLocalizedLabel = label
            })
        }
        val ctrl = Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        var act: Activity = ctrl.get()
        if (screen == "control") {
            val f = HomeActivity::class.java.getDeclaredField("control").apply { isAccessible = true }
            (f.get(act) as ControlCenter).open()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        } else if (screen == "settings") {
            val c2 = Robolectric.buildActivity(SettingsActivity::class.java).create().start().resume().visible()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            act = c2.get()
        }
        val root: View = act.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(out, screen + "_" + java.util.Locale.getDefault().language + ".png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun renderControl() = render("control")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderControlAr() = render("control")
    @Test fun renderSettings() = render("settings")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderSettingsAr() = render("settings")
}
