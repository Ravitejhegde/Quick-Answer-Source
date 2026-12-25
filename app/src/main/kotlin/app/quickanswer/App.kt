package app.quickanswer

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.quickanswer.core.Ollama
import app.quickanswer.core.Pack
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Listening and studying", NotificationManager.IMPORTANCE_LOW))
        // If the phone killed the app while listening, the sound it had muted is still off.
        val s = Settings(this)
        if (s.muted) { runCatching { getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }; s.muted = false }
    }
    companion object { const val CHANNEL = "work" }
}

class Settings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun text(name: String, default: String = "") = p.getString(name, default) ?: default
    private fun put(name: String, value: String) = p.edit().putString(name, value).apply()

    var address: String get() = text("address"); set(v) = put("address", v.trim())
    var model: String get() = text("model"); set(v) = put("model", v)
    var ear: String get() = text("ear", PHONE); set(v) = put("ear", v)
    var size: Int get() = p.getInt("size", 24); set(v) = p.edit().putInt("size", v).apply()
    var speed: Long get() = p.getLong("speed", 0); set(v) = p.edit().putLong("speed", v).apply()
    var muted: Boolean get() = p.getBoolean("muted", false); set(v) { p.edit().putBoolean("muted", v).commit() }
    var key: String get() = text("key").let { if (it.isEmpty()) "" else Vault.open(it) }; set(v) = put("key", if (v.isBlank()) "" else Vault.seal(v.trim()))

    val ready get() = address.isNotEmpty() && model.isNotEmpty()

    /** Does network name lookup when a key is set, so call it away from the screen thread. */
    fun ollama(): Ollama {
        val secret = key
        val safe = secret.isEmpty() || Ollama.normalise(address).startsWith("https://") || runCatching { InetAddress.getByName(URI(Ollama.normalise(address)).host).let { it.isSiteLocalAddress || it.isLoopbackAddress } }.getOrDefault(false)
        return Ollama(address, model, if (safe) secret else "")
    }

    fun clear() = p.edit().clear().apply()

    companion object { const val PHONE = "phone"; const val OFFLINE = "offline" }
}

/** Keeps the access key encrypted with a key that never leaves the phone's secure storage. */
private object Vault {
    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("quick-answer", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("quick-answer", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun seal(v: String): String { val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }; return Base64.encodeToString(c.iv + c.doFinal(v.toByteArray()), Base64.NO_WRAP) }
    fun open(v: String): String = runCatching {
        val b = Base64.decode(v, Base64.NO_WRAP)
        String(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, b, 0, 12)) }.doFinal(b, 12, b.size - 12))
    }.getOrDefault("")
}

/** Topics, kept in the app's private folder on the phone. */
class Store(context: Context) {
    private val folder = File(context.filesDir, "topics").apply { mkdirs() }
    private fun file(id: String) = File(folder, "$id.json")

    fun save(pack: Pack) = synchronized(LOCK) {
        val part = File(folder, "${pack.id}.part"); part.writeText(pack.toJson())
        if (!part.renameTo(file(pack.id))) throw java.io.IOException("Could not save the topic. Is the phone storage full?")
    }
    fun load(id: String): Pack? = synchronized(LOCK) { runCatching { Pack.fromJson(file(id).readText()) }.getOrNull() }
    fun all(): List<Pack> = (folder.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { runCatching { Pack.fromJson(it.readText()) }.getOrNull() }.sortedByDescending { it.created }
    fun delete(id: String) = file(id).delete()
    companion object { private val LOCK = Any() }
}
