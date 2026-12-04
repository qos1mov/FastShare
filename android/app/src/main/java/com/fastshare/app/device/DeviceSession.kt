package com.fastshare.app.device

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.fastshare.app.BuildConfig
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.RegisterRequest
import com.fastshare.app.network.TokenProvider
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException

/** Persistence for the session; the token is only ever stored encrypted. */
interface SessionStorage {
    var deviceId: String?
    var encryptedToken: String?
    fun clear()
}

class PrefsSessionStorage(context: Context) : SessionStorage {
    private val prefs = context.applicationContext.getSharedPreferences("fastshare_session", Context.MODE_PRIVATE)

    override var deviceId: String?
        get() = prefs.getString(KEY_DEVICE_ID, null)
        set(value) = prefs.edit { putString(KEY_DEVICE_ID, value) }

    override var encryptedToken: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) = prefs.edit { putString(KEY_TOKEN, value) }

    override fun clear() = prefs.edit { clear() }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_TOKEN = "token_enc"
    }
}

/** Thrown when the server keeps rejecting the session after one recovery attempt. */
class SessionUnavailableException(cause: Throwable) : Exception("session could not be recovered", cause)

/**
 * Device identity and bearer token.
 *
 * - The token is encrypted with [CryptoStore] (AES-GCM, Android Keystore); plaintext is kept only in memory.
 * - [withSession] recovers from a 401 exactly once by re-registering, then surfaces
 *   [SessionUnavailableException] instead of looping.
 * - Registration is guarded by a Mutex so concurrent callers register once.
 */
class DeviceSession(
    private val storage: SessionStorage,
    private val crypto: CryptoStore,
    private val deviceName: String = Build.MODEL ?: "Android",
    private val appVersion: String = BuildConfig.VERSION_NAME,
) : TokenProvider {
    private val lock = Mutex()

    @Volatile
    private var cachedToken: String? = null

    lateinit var api: FastShareApi

    val deviceId: String? get() = storage.deviceId

    override fun token(): String? {
        cachedToken?.let { return it }
        val enc = storage.encryptedToken ?: return null
        val plain = crypto.decrypt(enc)
        if (plain == null) {
            // Key lost or data tampered: drop the unusable session.
            storage.clear()
            return null
        }
        cachedToken = plain
        return plain
    }

    suspend fun ensureRegistered(): String = lock.withLock {
        val existing = storage.deviceId
        if (existing != null && token() != null) existing else registerLocked()
    }

    private suspend fun registerLocked(): String {
        cachedToken = null
        storage.clear()
        val response = api.register(RegisterRequest(name = deviceName.take(64), appVersion = appVersion))
        storage.deviceId = response.deviceId
        storage.encryptedToken = crypto.encrypt(response.token)
        cachedToken = response.token
        return response.deviceId
    }

    /** Rotates the token; the old one stops working on the server immediately. */
    suspend fun rotate() = lock.withLock {
        val response = api.rotate()
        storage.encryptedToken = crypto.encrypt(response.token)
        cachedToken = response.token
    }

    /** Runs [block] with a valid session, recovering from one 401 by re-registering. */
    suspend fun <T> withSession(block: suspend () -> T): T {
        ensureRegistered()
        return try {
            block()
        } catch (e: HttpException) {
            if (e.code() != 401) throw e
            lock.withLock { registerLocked() }
            try {
                block()
            } catch (second: HttpException) {
                if (second.code() == 401) throw SessionUnavailableException(second) else throw second
            }
        }
    }

    fun signOutLocally() {
        cachedToken = null
        storage.clear()
    }
}
