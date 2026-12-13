package com.aleksejeei.amini.data.remote.api

import com.aleksejeei.amini.data.remote.dto.AddMemberRequestDto
import com.aleksejeei.amini.data.remote.dto.ChangeRoleRequestDto
import com.aleksejeei.amini.data.remote.dto.ChatDto
import com.aleksejeei.amini.data.remote.dto.ChatsResponseDto
import com.aleksejeei.amini.data.remote.dto.ChangePasswordRequestDto
import com.aleksejeei.amini.data.remote.dto.CreateGroupRequestDto
import com.aleksejeei.amini.data.remote.dto.CreateGroupResponseDto
import com.aleksejeei.amini.data.remote.dto.DeviceDto
import com.aleksejeei.amini.data.remote.dto.DevicesResponseDto
import com.aleksejeei.amini.data.remote.dto.FileUploadResponseDto
import com.aleksejeei.amini.data.remote.dto.HistoryResponseDto
import com.aleksejeei.amini.data.remote.dto.KeyBackupDto
import com.aleksejeei.amini.data.remote.dto.KeyBackupRequestDto
import com.aleksejeei.amini.data.remote.dto.KeyBackupsResponseDto
import com.aleksejeei.amini.data.remote.dto.LoginRequestDto
import com.aleksejeei.amini.data.remote.dto.LoginResponseDto
import com.aleksejeei.amini.data.remote.dto.NotificationsMutedRequestDto
import com.aleksejeei.amini.data.remote.dto.PublishDeviceKeyRequestDto
import com.aleksejeei.amini.data.remote.dto.PublishDeviceKeyResponseDto
import com.aleksejeei.amini.data.remote.dto.RecoveryPageDto
import com.aleksejeei.amini.data.remote.dto.RecoverySubmitRequestDto
import com.aleksejeei.amini.data.remote.dto.RecoverySubmitResponseDto
import com.aleksejeei.amini.data.remote.dto.RefreshResponseDto
import com.aleksejeei.amini.data.remote.dto.RegisterRequestDto
import com.aleksejeei.amini.data.remote.dto.RenameDeviceRequestDto
import com.aleksejeei.amini.data.remote.dto.SyncResponseDto
import com.aleksejeei.amini.data.remote.dto.UserDto
import com.aleksejeei.amini.data.remote.dto.UserKeysResponseDto
import com.aleksejeei.amini.data.remote.dto.UsersResponseDto
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import kotlinx.serialization.json.JsonElement
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface AminiApi {
    @POST("register")
    suspend fun register(@Body body: RegisterRequestDto): Response<UserDto>

    @POST("login")
    suspend fun login(@Body body: LoginRequestDto): Response<LoginResponseDto>

    @POST("auth/refresh")
    suspend fun refresh(): Response<RefreshResponseDto>

    @POST("logout")
    suspend fun logout(): Response<Void?>

    @POST("auth/change-password")
    suspend fun changePassword(@Body body: ChangePasswordRequestDto): Response<Void?>

    @GET("me/export")
    suspend fun exportMe(): Response<JsonElement>

    @DELETE("me")
    suspend fun deleteMe(): Response<Void?>

    @GET("users")
    suspend fun getUsers(
        @Query("q") query: String? = null,
        @Query("limit") limit: Int = 50,
        @Query("cursor") cursor: String? = null,
    ): Response<UsersResponseDto>

    @GET("users/{user_id}/keys")
    suspend fun getUserKeys(@Path("user_id") userId: String): Response<UserKeysResponseDto>

    @GET("devices")
    suspend fun getDevices(): Response<DevicesResponseDto>

    @POST("devices")
    suspend fun publishDeviceKey(@Body body: PublishDeviceKeyRequestDto): Response<PublishDeviceKeyResponseDto>

    @PATCH("devices/{device_id}")
    suspend fun renameDevice(
        @Path("device_id") deviceId: String,
        @Body body: RenameDeviceRequestDto,
    ): Response<DeviceDto>

    @DELETE("devices/{device_id}")
    suspend fun revokeDevice(@Path("device_id") deviceId: String): Response<Void?>

    @GET("chats")
    suspend fun getChats(): Response<ChatsResponseDto>

    @GET("chats/{chat_id}")
    suspend fun getChat(@Path("chat_id") chatId: String): Response<ChatDto>

    @PATCH("chats/{chat_id}/notifications")
    suspend fun setNotificationsMuted(
        @Path("chat_id") chatId: String,
        @Body body: NotificationsMutedRequestDto,
    ): Response<Void?>

    @POST("groups")
    suspend fun createGroup(@Body body: CreateGroupRequestDto): Response<CreateGroupResponseDto>

    @GET("groups")
    suspend fun getGroups(): Response<ChatsResponseDto>

    @GET("groups/{chat_id}")
    suspend fun getGroup(@Path("chat_id") chatId: String): Response<ChatDto>

    @POST("groups/{chat_id}/members")
    suspend fun addGroupMember(
        @Path("chat_id") chatId: String,
        @Body body: AddMemberRequestDto,
    ): Response<Void?>

    @DELETE("groups/{chat_id}/members/{user_id}")
    suspend fun removeGroupMember(
        @Path("chat_id") chatId: String,
        @Path("user_id") userId: String,
    ): Response<Void?>

    @PATCH("groups/{chat_id}/members/{user_id}")
    suspend fun changeGroupRole(
        @Path("chat_id") chatId: String,
        @Path("user_id") userId: String,
        @Body body: ChangeRoleRequestDto,
    ): Response<Void?>

    @GET("history")
    suspend fun getHistory(
        @Query("chat_id") chatId: String,
        @Query("before") before: String? = null,
        @Query("limit") limit: Int = 50,
    ): Response<HistoryResponseDto>

    @GET("sync")
    suspend fun getSync(
        @Query("since_seq") sinceSeq: Long,
        @Query("limit") limit: Int = 500,
    ): Response<SyncResponseDto>

    @Multipart
    @POST("files")
    suspend fun uploadFile(
        @Part("chat_id") chatId: RequestBody,
        @Part("declared_type") declaredType: RequestBody,
        @Part file: MultipartBody.Part,
    ): Response<FileUploadResponseDto>

    @Streaming
    @GET("files/{file_id}")
    suspend fun downloadFile(@Path("file_id") fileId: String): Response<ResponseBody>


    @GET("history/recovery")
    suspend fun getRecoveryHistory(
        @Query("source_device_id") sourceDeviceId: String,
        @Query("after_seq") afterSeq: Long,
        @Query("limit") limit: Int = 100,
    ): Response<RecoveryPageDto>

    @POST("history/recovery")
    suspend fun submitRecoveryKeys(@Body body: RecoverySubmitRequestDto): Response<RecoverySubmitResponseDto>

    @PUT("devices/{device_id}/key-backup")
    suspend fun putKeyBackup(
        @Path("device_id") deviceId: String,
        @Body body: KeyBackupRequestDto,
    ): Response<KeyBackupDto>

    @GET("me/key-backups")
    suspend fun getKeyBackups(): Response<KeyBackupsResponseDto>

    @DELETE("devices/{device_id}/key-backup")
    suspend fun deleteKeyBackup(@Path("device_id") deviceId: String): Response<Void?>
}
