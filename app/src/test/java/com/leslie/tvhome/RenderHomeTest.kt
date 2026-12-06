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
    fun renderHome() {
        val out = File(System.getProperty("render.out") ?: "/tmp/render").also { it.mkdirs() }
        Prefs(ApplicationProvider.getApplicationContext()).apply { welcomeCompleted = true; adbAuthorized = true; intro = Prefs.INTRO_OFF }
        val ctrl = Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        val act: Activity = ctrl.get()
        val root: View = act.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(out, "home_" + java.util.Locale.getDefault().language + ".png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
