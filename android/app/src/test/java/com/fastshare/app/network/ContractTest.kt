package com.fastshare.app.network

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.Types
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Every backend contract fixture must parse into the app's models, with no unknown fields. */
class ContractTest {
    private val moshi = NetworkModule.moshi
    private val dir = File(requireNotNull(System.getProperty("fastshare.contractDir")) { "fastshare.contractDir not set" })

    private fun adapterFor(name: String, json: String): JsonAdapter<*> {
        val strict = { a: JsonAdapter<*> -> a.failOnUnknown() }
        return when {
            name.startsWith("ws_") -> moshi.adapter(WsServerFrame::class.java)
            name.startsWith("error_") -> strict(moshi.adapter(ErrorResponse::class.java))
            name == "app_version" -> strict(moshi.adapter(AppVersionInfo::class.java))
            name == "device_register" || name == "device_rotate" -> strict(moshi.adapter(TokenResponse::class.java))
            name == "device_heartbeat" -> strict(moshi.adapter(HeartbeatResponse::class.java))
            name == "device_list" -> strict(
                moshi.adapter<List<PeerDevice>>(Types.newParameterizedType(List::class.java, PeerDevice::class.java))
            )
            name == "pairing_code" -> strict(moshi.adapter(PairingCodeResponse::class.java))
            name == "pairing_claim" -> strict(moshi.adapter(PairingClaimResponse::class.java))
            name == "transfer_accept" -> strict(moshi.adapter(GrantResponse::class.java))
            name == "transfer_release" -> strict(moshi.adapter(ReleaseResponse::class.java))
            name.startsWith("transfer_") && json.trimStart().startsWith("[") ->
                strict(moshi.adapter<List<TransferView>>(Types.newParameterizedType(List::class.java, TransferView::class.java)))
            name.startsWith("transfer_") -> strict(moshi.adapter(TransferView::class.java))
            else -> throw AssertionError("no model mapped for contract fixture $name")
        }
    }

    @Test
    fun fixturesExist() {
        val files = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        assertTrue("expected contract fixtures in $dir", files.size >= 10)
    }

    @Test
    fun everyFixtureParses() {
        val files = dir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }
        assertFalse(files.isEmpty())
        val failures = mutableListOf<String>()
        for (file in files) {
            val json = file.readText()
            try {
                assertNotNull(adapterFor(file.nameWithoutExtension, json).fromJson(json))
            } catch (e: Throwable) {
                failures += "${file.name}: ${e.message}"
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }
}
