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

    private fun setupHome(): HomeActivity {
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
        return ctrl.get()
    }

    private fun <T : View> findFirst(v: View, cls: Class<T>): T? {
        if (cls.isInstance(v)) return cls.cast(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) {
            val r = findFirst(v.getChildAt(i), cls); if (r != null) return r
        }
        return null
    }

    private fun render(screen: String = "home") {
        val out = File(System.getProperty("render.out") ?: "/tmp/render").also { it.mkdirs() }
        var act: Activity = setupHome()
        if (screen == "control") {
            val f = HomeActivity::class.java.getDeclaredField("control").apply { isAccessible = true }
            (f.get(act) as ControlCenter).open()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        } else if (screen == "prayer") {
            (act as HomeActivity).showPrayerAlert(Prayer.ASR, java.time.ZonedDateTime.now().plusMinutes(8).plusSeconds(23))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        } else if (screen == "wifi" || screen == "wifi_list") {
            val app2 = ApplicationProvider.getApplicationContext<android.app.Application>()
            org.robolectric.Shadows.shadowOf(app2).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
            val wm = app2.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val swm = org.robolectric.Shadows.shadowOf(wm)
            @Suppress("DEPRECATION") wm.setWifiEnabled(true)
            val info = org.robolectric.shadow.api.Shadow.newInstanceOf(android.net.wifi.WifiInfo::class.java)
            org.robolectric.Shadows.shadowOf(info).apply {
                setSSID("\"Home-5G\""); setRssi(-52); setLinkSpeed(866)
            }
            swm.setConnectionInfo(info)
            swm.setScanResults(listOf(
                org.robolectric.shadows.ShadowScanResult.newInstance("Home-5G", "aa:bb:cc:00:00:01", "[WPA2-PSK-CCMP][ESS]", -52, 5180),
                org.robolectric.shadows.ShadowScanResult.newInstance("Majlis", "aa:bb:cc:00:00:02", "[WPA2-PSK-CCMP][ESS]", -61, 2437),
                org.robolectric.shadows.ShadowScanResult.newInstance("Cafe Guest", "aa:bb:cc:00:00:03", "[ESS]", -70, 2462),
                org.robolectric.shadows.ShadowScanResult.newInstance("Salon", "aa:bb:cc:00:00:05", "[WPA2-PSK-CCMP][ESS]", -75, 2412),
                org.robolectric.shadows.ShadowScanResult.newInstance("Guest-Open", "aa:bb:cc:00:00:06", "[ESS]", -58, 2412),
                org.robolectric.shadows.ShadowScanResult.newInstance("Neighbor", "aa:bb:cc:00:00:04", "[WPA2-PSK-CCMP][WPS][ESS]", -84, 2412),
            ))
            val c2 = Robolectric.buildActivity(SettingsActivity::class.java).create().start().resume().visible()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            act = c2.get()
            val pageCls = Class.forName("com.leslie.tvhome.SettingsActivity\$Page")
            val wifiPage = pageCls.getField("WIFI").get(null)
            SettingsActivity::class.java.getDeclaredMethod("open", pageCls).apply { isAccessible = true }.invoke(act, wifiPage)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            if (screen == "wifi_list") {
                val sf = SettingsActivity::class.java.getDeclaredField("scroll").apply { isAccessible = true }
                
            }
        } else if (screen == "wifi_password") {
            val app2 = ApplicationProvider.getApplicationContext<android.app.Application>()
            org.robolectric.Shadows.shadowOf(app2).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
            val wm = app2.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            @Suppress("DEPRECATION") wm.setWifiEnabled(true)
            val c2 = Robolectric.buildActivity(SettingsActivity::class.java).create().start().resume().visible()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            act = c2.get()
            val net = WifiSettings.Network("Majlis", true, 3, false, false)
            SettingsActivity::class.java.getDeclaredMethod("wifiPassword", WifiSettings.Network::class.java).apply { isAccessible = true }.invoke(act, net)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            // Render the dialog window (it is a separate window from the activity).
            val dlgField = SettingsActivity::class.java.getDeclaredField("activeDialog").apply { isAccessible = true }
            val dlg = dlgField.get(act) as android.app.Dialog
            // Type a partial password and focus the keyboard so the render shows both states.
            val dv = dlg.window!!.decorView
            findFirst(dv, android.widget.EditText::class.java)?.setText("maj1")
            findFirst(dv, OnScreenKeyboard::class.java)?.apply { if (java.util.Locale.getDefault().language == "ar") showArabic(); requestFocus() }
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            val behind: View = act.window.decorView
            behind.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
            behind.layout(0, 0, 1920, 1080)
            val root2: View = dlg.window!!.decorView
            root2.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
            root2.layout(0, 0, 1920, 1080)
            val bmp2 = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp2)
            behind.draw(cv)
            root2.draw(cv)
            FileOutputStream(File(out, screen + "_" + java.util.Locale.getDefault().language + (if (act.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES) "_night" else "") + ".png")).use { bmp2.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return
        } else if (screen == "settings") {
            val c2 = Robolectric.buildActivity(SettingsActivity::class.java).create().start().resume().visible()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
            act = c2.get()
        }
        val root: View = act.window.decorView
        val hh = if (screen == "wifi_list") 2000 else 1080  // taller virtual screen so the whole list shows
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hh, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, hh)
        val bmp = Bitmap.createBitmap(1920, hh, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(out, screen + "_" + java.util.Locale.getDefault().language + ".png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Big zoomed sheet of the Wi-Fi icon at all four levels (open, locked, connected) plus the gear. */
    @Test fun renderIcons() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val cell = 420
        val bmp = Bitmap.createBitmap(cell * 5, cell * 3, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp); cv.drawColor(android.graphics.Color.rgb(40, 56, 82))
        for (row in 0..2) for (lv in 1..4) {
            val d = WifiIcon(lv, secured = row >= 1, connected = row == 2)
            d.setBounds(lv * 0 + (lv - 1) * cell + 20, row * cell + 120, (lv - 1) * cell + 20 + cell - 40, row * cell + 120 + 170)
            d.draw(cv)
        }
        val g = GearView(ctx); g.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY))
        g.layout(0, 0, 300, 300); cv.translate(4f * cell + 60, 60f); g.draw(cv)
        FileOutputStream(File(File("/tmp/render").also { it.mkdirs() }, "icons_" + java.util.Locale.getDefault().language + ".png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderIconsAr() = renderIcons()

    @Test fun renderSplash() {
        val out = File(System.getProperty("render.out") ?: "/tmp/render").also { it.mkdirs() }
        val act = Robolectric.buildActivity(Activity::class.java).create().start().resume().visible().get()
        val w = Welcome(act, {}, {})
        act.setContentView(w)
        w.resume()
        Thread.sleep(1500)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        w.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        w.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, 1920, 1080); w.draw(Canvas(bmp))
        FileOutputStream(File(out, "splash.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun renderWifiList() = render("wifi_list")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderWifiListAr() = render("wifi_list")
    @Test fun renderWifiPassword() = render("wifi_password")
    @Test @Config(sdk = [34], qualifiers = "w960dp-h540dp-land-night-xhdpi") fun renderWifiPasswordNight() = render("wifi_password")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-night-xhdpi") fun renderWifiPasswordArNight() = render("wifi_password")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderWifiPasswordAr() = render("wifi_password")
    @Test fun renderControl() = render("control")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderControlAr() = render("control")
    @Test fun renderPrayer() = render("prayer")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderPrayerAr() = render("prayer")
    @Test fun renderWifi() = render("wifi")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderWifiAr() = render("wifi")
    @Test fun renderSettings() = render("settings")
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderSettingsAr() = render("settings")

    /**
     * Drives the real alert frame by frame: intro, time-compressed countdown, finish, exit.
     * Robolectric completes ViewPropertyAnimator instantly, so the intro and exit frames apply the
     * app's own animation parameters (OvershootInterpolator 1.1, 650 ms in / 380 ms out, -120 dp
     * slide, 0.92 scale) manually. Countdown, ring, texts and layout are the real view.
     */
    @Test
    @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi")
    fun renderPrayerVideo() = prayerVideo()

    @Test
    @Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
    fun renderPrayerVideoEn() = prayerVideo()

    private fun prayerVideo() {
        val dir = File("/tmp/frames_" + java.util.Locale.getDefault().language).also { it.deleteRecursively(); it.mkdirs() }
        val act = setupHome()
        val root = act.window.decorView as android.widget.FrameLayout
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        var offset = 0L
        val t0 = java.time.ZonedDateTime.now()
        PrayerAlertView.testClock = { t0.plus(java.time.Duration.ofMillis(offset)) }
        val v = PrayerAlertView(act, Prayer.ASR, t0.plusSeconds(600)) { }
        val content = HomeActivity::class.java.getDeclaredField("root").apply { isAccessible = true }.get(act) as android.widget.FrameLayout
        content.addView(v, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL).apply { topMargin = act.dp(36) })
        v.start()  // the app's own entry point: begins the real 1 s tick
        var n = 0
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        fun snap() {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            bmp.eraseColor(android.graphics.Color.BLACK)
            root.draw(canvas)
            FileOutputStream(File(dir, "f%04d.jpg".format(java.util.Locale.US, n++))).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }
        val drop = act.dp(120).toFloat()
        val interp = android.view.animation.OvershootInterpolator(1.1f)
        // Intro: 650 ms of the real spring curve, 20 frames.
        for (i in 0..19) {
            val p = interp.getInterpolation((i * 33f / 650f).coerceAtMost(1f))
            v.translationY = -drop * (1 - p); v.scaleX = 0.92f + 0.08f * p; v.scaleY = 0.92f + 0.08f * p; v.alpha = p
            snap()
        }
        v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f
        // Countdown: 75 s at 500 ms per frame (time-compressed 15x).
        repeat(300) { offset += 2000; org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(2000)); snap() }
        repeat(16) { offset += 33; org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(33)); snap() }  // pulse
        repeat(30) { offset += 2000; org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(2000)); snap() }  // hold final state (60 s)
        // Exit: the real 380 ms slide-up fade, driven by hand.
        for (i in 1..12) {
            val p = i / 12f
            v.translationY = -drop * p; v.alpha = 1 - p
            snap()
        }
        content.removeView(v)
        repeat(6) { snap() }
        PrayerAlertView.testClock = null
        println("FRAMES " + n)
    }

    @Test @Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi") fun renderWifiVideoEn() = wifiVideo()
    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi") fun renderWifiVideoAr() = wifiVideo()

    /** Real Settings Wi-Fi page driven frame by frame: focus a network, type the password on the real keyboard, connect. */
    private fun wifiVideo() {
        val lang = java.util.Locale.getDefault().language
        val dir = File("/tmp/wframes_$lang").also { it.deleteRecursively(); it.mkdirs() }
        val app2 = ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(app2).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        val wm = app2.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val swm = org.robolectric.Shadows.shadowOf(wm)
        @Suppress("DEPRECATION") wm.setWifiEnabled(true)
        fun connectedTo(name: String) {
            val info = org.robolectric.shadow.api.Shadow.newInstanceOf(android.net.wifi.WifiInfo::class.java)
            org.robolectric.Shadows.shadowOf(info).apply { setSSID("\"$name\""); setRssi(-52); setLinkSpeed(866) }
            swm.setConnectionInfo(info)
        }
        connectedTo("Home-5G")
        swm.setScanResults(listOf(
            org.robolectric.shadows.ShadowScanResult.newInstance("Home-5G", "aa:bb:cc:00:00:01", "[WPA2-PSK-CCMP][ESS]", -52, 5180),
            org.robolectric.shadows.ShadowScanResult.newInstance("Majlis", "aa:bb:cc:00:00:02", "[WPA2-PSK-CCMP][ESS]", -61, 2437),
            org.robolectric.shadows.ShadowScanResult.newInstance("Cafe Guest", "aa:bb:cc:00:00:03", "[ESS]", -70, 2462),
            org.robolectric.shadows.ShadowScanResult.newInstance("Salon", "aa:bb:cc:00:00:05", "[WPA2-PSK-CCMP][ESS]", -75, 2412),
        ))
        val c2 = Robolectric.buildActivity(SettingsActivity::class.java).create().start().resume().visible()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        val act = c2.get()
        val pageCls = Class.forName("com.leslie.tvhome.SettingsActivity\$Page")
        SettingsActivity::class.java.getDeclaredMethod("open", pageCls).apply { isAccessible = true }.invoke(act, pageCls.getField("WIFI").get(null))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val caps = StringBuilder()
        var n = 0
        fun lay(v: View) {
            v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, 1920, 1080)
        }
        fun snap(cap: String, times: Int = 1) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            val dlg = runCatching { SettingsActivity::class.java.getDeclaredField("activeDialog").apply { isAccessible = true }.get(act) as? android.app.Dialog }.getOrNull()
            repeat(times) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper(83, java.util.concurrent.TimeUnit.MILLISECONDS)
                bmp.eraseColor(android.graphics.Color.BLACK)
                lay(act.window.decorView); act.window.decorView.draw(cv)
                if (dlg != null && dlg.isShowing) { lay(dlg.window!!.decorView); dlg.window!!.decorView.draw(cv) }
                FileOutputStream(File(dir, "f%04d.jpg".format(java.util.Locale.US, n++))).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                caps.append(cap).append('\n')
            }
        }
        fun allViews(v: View, out: MutableList<View> = ArrayList()): MutableList<View> {
            out.add(v); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) allViews(v.getChildAt(i), out); return out
        }
        fun rowFor(root: View, label: String): View? {
            val tv = allViews(root).firstOrNull { it is android.widget.TextView && it.text.toString() == label } ?: return null
            var p: View? = tv
            while (p != null && !(p.isClickable && p.isFocusable)) p = p.parent as? View
            return p
        }
        val T0 = "Wi-Fi page (sample networks)"
        snap(T0, 36)
        val majlis = rowFor(act.window.decorView, "Majlis")!!
        // Walk focus down the list with the real focus system.
        val ids = listOf("Home-5G", "Majlis")
        for (name in ids) { val rr = rowFor(act.window.decorView, name); println("FOCUSDBG " + name + " found=" + (rr != null) + " req=" + rr?.requestFocusFromTouch() + " focused=" + rr?.isFocused + " touch=" + rr?.isInTouchMode + " focusableTouch=" + rr?.isFocusableInTouchMode); org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS); snap("Selecting a network", 8) }
        majlis.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        snap("Password dialog opens", 8)
        val dlg = SettingsActivity::class.java.getDeclaredField("activeDialog").apply { isAccessible = true }.get(act) as android.app.Dialog
        val dv = dlg.window!!.decorView
        val field = findFirst(dv, android.widget.EditText::class.java)!!
        val kb = findFirst(dv, OnScreenKeyboard::class.java)!!
        kb.requestFocus()
        val rowsM = OnScreenKeyboard::class.java.getDeclaredMethod("rows").apply { isAccessible = true }
        val fr = OnScreenKeyboard::class.java.getDeclaredField("focusRow").apply { isAccessible = true }
        val fc = OnScreenKeyboard::class.java.getDeclaredField("focusCol").apply { isAccessible = true }
        fun press(match: (Any) -> Boolean) {
            val rows = rowsM.invoke(kb) as List<*>
            for ((ri, row) in rows.withIndex()) for ((ci, k) in (row as List<*>).withIndex()) if (match(k!!)) {
                fr.setInt(kb, ri); fc.setInt(kb, ci); kb.invalidate(); snap("Typing the password on the on-screen keyboard", 2)
                kb.onKeyUp(android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
                snap("Typing the password on the on-screen keyboard", 2)
                return
            }
        }
        fun text(k: Any) = k.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(k) as String?
        fun id(k: Any) = k.javaClass.getDeclaredField("id").apply { isAccessible = true }.get(k) as String?
        for (ch in "majlis2024") press { text(it) == ch.toString() }
        press { id(it) == "eye" }
        snap("Showing the password", 8)
        press { id(it) == "eye" }
        // Connect: the dialog's primary button, which runs the app's real connect path.
        val btn = allViews(dv).firstOrNull { it is android.widget.TextView && it.text.toString() == I18n.text(R.string.wifi_connect) }!!
        snap("Pressing Connect", 6)
        connectedTo("Home-5G")
        btn.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS)
        snap("Connecting (sample: simulated connection)", 14)
        connectedTo("Majlis")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS)
        snap("Connected (sample: simulated connection)", 24)
        File(dir, "captions.txt").writeText(caps.toString())
        println("FRAMES " + n + " field=" + field.text)
    }

    @Test @Config(sdk = [34], qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi")
    fun renderHeritageSaver() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File("/tmp/hframes").also { it.deleteRecursively(); it.mkdirs() }
        var now = 0L
        val v = HeritageView(ctx)
        v.timeSource = { now }
        v.slideMillis = 8000
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1280, 720)
        v.start()
        val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        var n = 0
        val total = 8000L * v.slideCount()
        while (now < total) {
            v.draw(cv)
            FileOutputStream(File(dir, "f%04d.jpg".format(java.util.Locale.US, n++))).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            now += 84
            if (n % 15 == 0) System.gc()
        }
        println("HFRAMES " + n)
    }
}
