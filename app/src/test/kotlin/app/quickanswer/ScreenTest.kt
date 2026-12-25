package app.quickanswer
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import app.quickanswer.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class ScreenTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun Activity.views() = all(findViewById(android.R.id.content))
    private fun Activity.texts() = views().filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }.map { it.text.toString() }.filter { it.isNotEmpty() }
    private fun Activity.tap(s: String) { val t = views().filterIsInstance<TextView>().first { it.text.toString() == s }; var v: View = t; while (!v.hasOnClickListeners()) v = v.parent as View; v.performClick(); ShadowLooper.idleMainLooper() }
    private fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 8000; while (!what()) { ShadowLooper.idleMainLooper(); Thread.sleep(20); assertTrue("too late", System.currentTimeMillis() < end) } }
    private fun saved(): Pack { val p = Pack("abc", "FreshRoute", NOTES, bank = Analyzer.STANDARD.map { Prepared(it.first(), it.drop(1), "") }, studied = true).copy(bank = Analyzer.STANDARD.map { Prepared(it.first(), it.drop(1), "") }.mapIndexed { i, b -> b.copy(answer = if (i == 0) "Yahh, so basically this app is for milk and vegetable delivery. Farmers put the stock, and homes order from the phone. Before this the orders came by phone call only, so it was getting mixed up." else "Hmm, see, we use PostgreSQL only. Orders, payment and stock must change together, that is why we went with that.") }); Store(app).save(p); return p }

    @Test fun home_and_new_topic() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(a.texts().contains("Set up"))
        a.tap("New topic"); a.tap("Save and study"); assertTrue(a.texts().contains("Write the topic name."))
        a.views().filterIsInstance<EditText>().let { it[0].setText("My dairy project"); it[1].setText(NOTES) }
       ; a.tap("Save and study")
        assertTrue(a.texts().toString(), a.texts().contains("Study now")); assertEquals(1, Store(app).all().size)
    }

    @Test fun topic_and_settings() {
        Settings(app).apply { address = "127.0.0.1"; model = "gemma4:e2b" }; saved()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(a.texts().any { it.startsWith("Ready, ") })
        a.tap("FreshRoute"); assertTrue(a.texts().contains("Start interview"))
        a.onBackPressed(); a.tap("Settings"); assertTrue(a.texts().contains("Find my PC"))
    }

    @Test fun live_interview() {
        Settings(app).apply { address = "127.0.0.1"; model = "none" }; saved()
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.tap("FreshRoute"); a.tap("Start interview")
        val i = Shadows.shadowOf(app).nextStartedService; assertEquals(LiveService.START, i.action)
        val c = Robolectric.buildService(LiveService::class.java, i).create().startCommand(0, 1); val s = c.get()
        wait { Live.note.isNotEmpty() || Live.listening }
        s.final("so what does this project do"); wait { a.texts().any { "vegetable delivery" in it } }
        s.final("but why not mongodb for this"); wait { Live.items.size == 2 && Live.items[1].done }
        s.final("yahh so basically this app is for milk and vegetable delivery farmers put the stock"); ShadowLooper.idleMainLooper(); assertEquals(2, Live.items.size)
        c.destroy(); ShadowLooper.idleMainLooper(); assertTrue(a.texts().contains("Interview ended"))
    }

    @Test @Config(sdk = [26]) fun works_on_android_8() { live_interview() }

    @Test @Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") fun small_dark_phone() {
        Settings(app).apply { address = "127.0.0.1"; model = "gemma4:e2b" }; saved()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); a.tap("FreshRoute"); a.onBackPressed(); a.tap("Settings"); assertTrue(a.texts().contains("Find my PC"))
    }

    @Test fun phone_voice_restarts_after_every_pause() {
        val info = android.content.pm.ResolveInfo().apply { serviceInfo = android.content.pm.ServiceInfo().apply { packageName = "x"; name = "y"; applicationInfo = android.content.pm.ApplicationInfo() } }
        Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(android.content.Intent("android.speech.RecognitionService"), info)
        val got = ArrayList<String>(); val bad = ArrayList<String>()
        val ear = PhoneEar(app, listOf("postgres"), object : Ear.Listener { override fun partial(text: String) { got.add("p:$text") }; override fun final(text: String) { got.add("f:$text") }; override fun state(listening: Boolean, note: String) {}; override fun failed(message: String) { bad.add(message) } })
        ear.start(); ShadowLooper.idleMainLooper()
        fun sh() = Shadows.shadowOf(org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        fun b(s: String) = android.os.Bundle().apply { putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(s)) }
        val first = sh().lastRecognizerIntent; assertEquals("en-IN", first.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE))
        sh().triggerOnPartialResults(b("what is")); sh().triggerOnResults(b("what is this")); ShadowLooper.idleMainLooper()
        assertNotSame("listening again", first, sh().lastRecognizerIntent)
        sh().triggerOnPartialResults(b("why post")); sh().triggerOnError(7); ShadowLooper.idleMainLooper()
        assertEquals(listOf("p:what is", "f:what is this", "p:why post", "f:why post"), got); assertTrue(bad.isEmpty()); ear.stop()
    }

    private companion object { const val NOTES = "FreshRoute delivers milk and vegetables.\nPostgreSQL was chosen because orders, payments and stock must change together in one transaction.\nThe backend is Python with FastAPI." }
}
