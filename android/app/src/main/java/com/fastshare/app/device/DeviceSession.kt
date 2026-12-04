package com.fastshare.app.device

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.fastshare.app.network.DeviceRegisterRequest
import com.fastshare.app.network.FastShareApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Holds local device identity (deviceId + token) after registration.
 * Persists in SharedPreferences.
 */
class DeviceSession(
    context: Context,
    private val api: FastShareApi = FastShareApi.create()
) {
    private val prefs = context.getSharedPreferences("fastshare_session", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    val deviceId: String?
        get() = prefs.getString(KEY_DEVICE_ID, null)

    val token: String?
        get() = prefs.getString(KEY_TOKEN, null)

    fun authHeader(): String? = token?.let { "Bearer $it" }

    suspend fun ensureRegistered(displayName: String? = null): Result<Unit> = mutex.withLock {
        if (deviceId != null && token != null) return Result.success(Unit)
        return try {
            val name = displayName
                ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android Device" }
            val resp = api.register(
                DeviceRegisterRequest(
                    name = name.take(64),
                    platform = "android",
                    appVersion = "0.1.0"
                )
            )
            prefs.edit {
                putString(KEY_DEVICE_ID, resp.deviceId)
                putString(KEY_TOKEN, resp.token)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun heartbeat(): Result<Unit> {
        val auth = authHeader() ?: return Result.failure(IllegalStateException("Not registered"))
        return try {
            api.heartbeat(auth)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_TOKEN = "token"
    }
}
