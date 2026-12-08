package com.fastshare.app.network

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Streaming

/**
 * Backend /api/v1 endpoints. The Authorization header is added by the shared
 * client's auth interceptor, never passed per call, so it cannot be logged by
 * accident. The base URL comes only from BuildConfig.API_BASE_URL.
 */
interface FastShareApi {
    @POST("api/v1/devices/register")
    suspend fun register(@Body body: RegisterRequest): TokenResponse

    @POST("api/v1/devices/me/rotate")
    suspend fun rotate(): TokenResponse

    @POST("api/v1/devices/me/revoke")
    suspend fun revoke()

    @POST("api/v1/devices/me/heartbeat")
    suspend fun heartbeat(): HeartbeatResponse

    @POST("api/v1/devices/pairing/code")
    suspend fun pairingCode(): PairingCodeResponse

    @POST("api/v1/devices/pairing/claim")
    suspend fun claimPairing(@Body body: PairingClaimRequest): PairingClaimResponse

    @GET("api/v1/devices")
    suspend fun pairedDevices(): List<PeerDevice>

    @POST("api/v1/transfers")
    suspend fun createTransfer(@Header("Idempotency-Key") idempotencyKey: String, @Body body: CreateTransferRequest): TransferView

    @GET("api/v1/transfers/{id}")
    suspend fun transfer(@Path("id") transferId: String): TransferView

    /** Streamed upload: the body is a RequestBody that reads the image in bounded chunks. */
    @PUT("api/v1/transfers/{id}/content")
    suspend fun uploadContent(@Path("id") transferId: String, @Body content: RequestBody): TransferView

    /** Source side: the hand carrying a held photo left the frame; opens the correlation window. */
    @POST("api/v1/transfers/{id}/hand-left")
    suspend fun handLeft(@Path("id") transferId: String): TransferView

    /** Receiver side: the release gesture claims the newest held transfer bound to this device. */
    @POST("api/v1/transfers/release")
    suspend fun release(): ReleaseResponse

    @POST("api/v1/transfers/{id}/accept")
    suspend fun accept(@Path("id") transferId: String): GrantResponse

    @POST("api/v1/transfers/{id}/reject")
    suspend fun reject(@Path("id") transferId: String): TransferView

    @POST("api/v1/transfers/{id}/cancel")
    suspend fun cancel(@Path("id") transferId: String): TransferView

    /** Streamed download; requires the single-use grant returned by [accept]. */
    @Streaming
    @GET("api/v1/transfers/{id}/content")
    suspend fun downloadContent(@Path("id") transferId: String, @Header("X-Download-Grant") grant: String): ResponseBody

    @POST("api/v1/transfers/{id}/complete")
    suspend fun complete(@Path("id") transferId: String, @Body body: CompleteRequest): TransferView

    /** Offers waiting for this receiver; re-read after every WebSocket (re)connect and offer frame. */
    @GET("api/v1/transfers/incoming")
    suspend fun incoming(): IncomingList

    @PUT("api/v1/devices/me/public-key")
    suspend fun publishPublicKey(@Body body: PublicKeyRequest)

    /** First pin wins on the server: the same pin again answers 204, a different one 409. */
    @PUT("api/v1/devices/me/tls-pin")
    suspend fun publishTlsPin(@Body body: TlsPinRequest)

    @POST("api/v1/preloads")
    suspend fun createPreload(@Body body: PreloadCreateRequest): PreloadCreated

    @PUT("api/v1/preloads/{id}/parts/{part}")
    suspend fun uploadPreloadPart(@Path("id") preloadId: String, @Path("part") part: String, @Body content: RequestBody)

    /** Streams while the source is still uploading; never buffered whole. */
    @Streaming
    @GET("api/v1/preloads/{id}/parts/{part}")
    suspend fun downloadPreloadPart(@Path("id") preloadId: String, @Path("part") part: String): ResponseBody

    @POST("api/v1/preloads/{id}/claim")
    suspend fun claimPreload(@Path("id") preloadId: String): PreloadClaimed

    @POST("api/v1/preloads/{id}/discard")
    suspend fun discardPreload(@Path("id") preloadId: String)

    @POST("api/v1/preloads/{id}/result")
    suspend fun reportPreloadResult(@Path("id") preloadId: String, @Body body: PreloadResultRequest)

    @GET("api/v1/app/version")
    suspend fun appVersion(): AppVersionInfo
}
