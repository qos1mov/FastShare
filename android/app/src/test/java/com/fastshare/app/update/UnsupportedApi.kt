package com.fastshare.app.update

import com.fastshare.app.network.AppVersionInfo
import com.fastshare.app.network.CompleteRequest
import com.fastshare.app.network.CreateTransferRequest
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.GrantResponse
import com.fastshare.app.network.HeartbeatResponse
import com.fastshare.app.network.IncomingList
import com.fastshare.app.network.PairingClaimRequest
import com.fastshare.app.network.PairingClaimResponse
import com.fastshare.app.network.PairingCodeResponse
import com.fastshare.app.network.PeerDevice
import com.fastshare.app.network.PreloadClaimed
import com.fastshare.app.network.PreloadCreateRequest
import com.fastshare.app.network.PreloadCreated
import com.fastshare.app.network.PreloadResultRequest
import com.fastshare.app.network.PublicKeyRequest
import com.fastshare.app.network.RegisterRequest
import com.fastshare.app.network.ReleaseResponse
import com.fastshare.app.network.TlsPinRequest
import com.fastshare.app.network.TokenResponse
import com.fastshare.app.network.TransferView
import okhttp3.RequestBody
import okhttp3.ResponseBody

/**
 * Test-only API stub. Every call fails, so a test that delegates to it must override
 * exactly the endpoints it exercises; an unexpected call is a test failure, not a silent pass.
 */
object UnsupportedApi : FastShareApi {
    private fun fail(name: String): Nothing = throw UnsupportedOperationException("unexpected API call: $name")

    override suspend fun register(body: RegisterRequest): TokenResponse = fail("register")

    override suspend fun rotate(): TokenResponse = fail("rotate")

    override suspend fun revoke() = fail("revoke")

    override suspend fun heartbeat(): HeartbeatResponse = fail("heartbeat")

    override suspend fun pairingCode(): PairingCodeResponse = fail("pairingCode")

    override suspend fun claimPairing(body: PairingClaimRequest): PairingClaimResponse = fail("claimPairing")

    override suspend fun pairedDevices(): List<PeerDevice> = fail("pairedDevices")

    override suspend fun createTransfer(idempotencyKey: String, body: CreateTransferRequest): TransferView = fail("createTransfer")

    override suspend fun transfer(transferId: String): TransferView = fail("transfer")

    override suspend fun uploadContent(transferId: String, body: RequestBody): TransferView = fail("uploadContent")

    override suspend fun handLeft(transferId: String): TransferView = fail("handLeft")

    override suspend fun release(): ReleaseResponse = fail("release")

    override suspend fun accept(transferId: String): GrantResponse = fail("accept")

    override suspend fun reject(transferId: String): TransferView = fail("reject")

    override suspend fun cancel(transferId: String): TransferView = fail("cancel")

    override suspend fun downloadContent(transferId: String, grant: String): ResponseBody = fail("downloadContent")

    override suspend fun complete(transferId: String, body: CompleteRequest): TransferView = fail("complete")

    override suspend fun incoming(): IncomingList = fail("incoming")

    override suspend fun appVersion(): AppVersionInfo = fail("appVersion")

    override suspend fun publishPublicKey(body: PublicKeyRequest) = fail("publishPublicKey")

    override suspend fun publishTlsPin(body: TlsPinRequest) = fail("publishTlsPin")

    override suspend fun createPreload(body: PreloadCreateRequest): PreloadCreated = fail("createPreload")

    override suspend fun uploadPreloadPart(preloadId: String, part: String, content: RequestBody) = fail("uploadPreloadPart")

    override suspend fun downloadPreloadPart(preloadId: String, part: String): ResponseBody = fail("downloadPreloadPart")

    override suspend fun claimPreload(preloadId: String): PreloadClaimed = fail("claimPreload")

    override suspend fun discardPreload(preloadId: String) = fail("discardPreload")

    override suspend fun reportPreloadResult(preloadId: String, body: PreloadResultRequest) = fail("reportPreloadResult")
}
