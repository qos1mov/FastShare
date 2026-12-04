package com.fastshare.app.network

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

interface FastShareApi {
    @POST("v1/devices/register")
    suspend fun register(@Body body: DeviceRegisterRequest): DeviceRegisterResponse

    @POST("v1/devices/heartbeat")
    suspend fun heartbeat(@Header("Authorization") auth: String)

    @GET("v1/devices/online")
    suspend fun listOnline(@Header("Authorization") auth: String): List<DeviceInfo>

    @POST("v1/transfers")
    suspend fun createTransfer(
        @Header("Authorization") auth: String,
        @Body body: TransferCreateRequest
    ): TransferInfo

    @Multipart
    @POST("v1/transfers/{id}/upload")
    suspend fun upload(
        @Header("Authorization") auth: String,
        @Path("id") transferId: String,
        @Part file: MultipartBody.Part
    ): Map<String, Any>

    @POST("v1/transfers/{id}/accept")
    suspend fun accept(
        @Header("Authorization") auth: String,
        @Path("id") transferId: String
    ): TransferInfo

    @POST("v1/transfers/{id}/reject")
    suspend fun reject(
        @Header("Authorization") auth: String,
        @Path("id") transferId: String
    ): TransferInfo

    @GET("v1/version")
    suspend fun version(): VersionInfo

    companion object {
        const val DEFAULT_BASE_URL = "http://10.0.2.2:8000/"

        fun create(baseUrl: String = DEFAULT_BASE_URL): FastShareApi {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .addInterceptor(logging)
                .build()
            val moshi = Moshi.Builder()
                .add(KotlinJsonAdapterFactory())
                .build()
            return Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(FastShareApi::class.java)
        }
    }
}
