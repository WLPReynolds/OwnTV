package tv.own.owntv.features.doorbell

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tv.own.owntv.core.player.PlayerBudget
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What this device does when the doorbell rings. */
enum class DoorbellMode { OFF, BANNER, CAMERA }

data class DoorbellConfig(
    val mode: DoorbellMode,
    val bannerSeconds: Int = 10,
    val cameraSeconds: Int = 60,
    val chime: Boolean = false,
    /** Null until signed in to Home Assistant. */
    val session: HaSession? = null,
    val doorbellId: String = "",
    val doorbellName: String = "",
    val cameraId: String = "",
    val cameraName: String = "",
)

/**
 * This device's doorbell settings. In a preferences file of their own rather than among the app's settings,
 * because each device has its own choice (a banner on the TV, the camera on the Streamer) and must never get
 * another's through a backup or a sync.
 *
 * The token is sealed with an Android Keystore key, as the OpenSubtitles sign-in is. If it cannot be read
 * back it is dropped, and the page asks to sign in again.
 */
class DoorbellStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** A television short of memory starts on the banner alone: no second video there unless asked for. */
    private val defaultMode = if (PlayerBudget.of(context).lowSpec) DoorbellMode.BANNER else DoorbellMode.CAMERA

    private val _config = MutableStateFlow(read())
    val config: StateFlow<DoorbellConfig> = _config.asStateFlow()

    fun update(change: (DoorbellConfig) -> DoorbellConfig) {
        val old = _config.value
        val new = change(old)
        if (new == old) return
        prefs.edit {
            putString(MODE, new.mode.name)
            putInt(BANNER, new.bannerSeconds)
            putInt(CAMERA, new.cameraSeconds)
            putBoolean(CHIME, new.chime)
            putString(DOORBELL_ID, new.doorbellId)
            putString(DOORBELL_NAME, new.doorbellName)
            putString(CAMERA_ID, new.cameraId)
            putString(CAMERA_NAME, new.cameraName)
            if (new.session != old.session) {
                val sealed = new.session?.let { s -> runCatching { seal(s.token) }.onFailure { Log.w(TAG, "could not seal the token: ${it.javaClass.simpleName}") }.getOrNull() }
                if (sealed == null) { remove(ADDRESS); remove(TOKEN) } else { putString(ADDRESS, new.session.address); putString(TOKEN, sealed) }
            }
        }
        _config.value = new
    }

    private fun read(): DoorbellConfig {
        val address = prefs.getString(ADDRESS, null)
        val sealed = prefs.getString(TOKEN, null)
        val session = if (address == null || sealed == null) null else runCatching { HaSession(address, open(sealed)) }
            .onFailure { Log.w(TAG, "the stored token is unreadable, signed out"); prefs.edit { remove(TOKEN) } }
            .getOrNull()
        return DoorbellConfig(
            mode = DoorbellMode.entries.firstOrNull { it.name == prefs.getString(MODE, null) } ?: defaultMode,
            bannerSeconds = prefs.getInt(BANNER, 10),
            cameraSeconds = prefs.getInt(CAMERA, 60),
            chime = prefs.getBoolean(CHIME, false),
            session = session,
            doorbellId = prefs.getString(DOORBELL_ID, null).orEmpty(),
            doorbellName = prefs.getString(DOORBELL_NAME, null).orEmpty(),
            cameraId = prefs.getString(CAMERA_ID, null).orEmpty(),
            cameraName = prefs.getString(CAMERA_NAME, null).orEmpty(),
        )
    }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keys.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun seal(text: String): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val body = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(body, Base64.NO_WRAP)
    }

    private fun open(sealed: String): String {
        val (iv, body) = sealed.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }

    private companion object {
        const val TAG = "Doorbell"
        const val PREFS = "doorbell"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "slightlygood_doorbell"
        const val CIPHER = "AES/GCM/NoPadding"
        const val MODE = "mode"
        const val BANNER = "banner_seconds"
        const val CAMERA = "camera_seconds"
        const val CHIME = "chime"
        const val ADDRESS = "address"
        const val TOKEN = "token"
        const val DOORBELL_ID = "doorbell_id"
        const val DOORBELL_NAME = "doorbell_name"
        const val CAMERA_ID = "camera_id"
        const val CAMERA_NAME = "camera_name"
    }
}
