package org.opencircle.network.api

import okhttp3.ResponseBody
import org.opencircle.network.dto.CirclesResponseDto
import org.opencircle.network.dto.LocationRequestResponseDto
import org.opencircle.network.dto.MembersResponseDto
import org.opencircle.network.dto.PlacesResponseDto
import org.opencircle.network.dto.UserMeDto
import retrofit2.Response
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

/**
 * Retrofit contract for the community-documented Life360 v3/v4 REST endpoints.
 * Note: These endpoints are NOT officially supported by Life360 as a public API.
 * Base URL defaults to https://api-cloudfront.life360.com/ and can be overridden
 * by the user for custom self-hosted bridges.
 */
interface Life360ApiService {
    @GET("v3/users/me")
    suspend fun getMe(
        @Header("Authorization") authorization: String
    ): Response<UserMeDto>

    @GET("v3/circles")
    suspend fun getCircles(
        @Header("Authorization") authorization: String
    ): Response<CirclesResponseDto>

    @GET("v4/circles")
    suspend fun getCirclesV4(
        @Header("Authorization") authorization: String
    ): Response<CirclesResponseDto>

    @GET("v3/circles/{circleId}/members")
    suspend fun getCircleMembers(
        @Header("Authorization") authorization: String,
        @Path("circleId") circleId: String
    ): Response<MembersResponseDto>

    @GET("v4/circles/{circleId}/members")
    suspend fun getCircleMembersV4(
        @Header("Authorization") authorization: String,
        @Path("circleId") circleId: String
    ): Response<MembersResponseDto>

    @GET("v3/circles/{circleId}/places")
    suspend fun getCirclePlaces(
        @Header("Authorization") authorization: String,
        @Path("circleId") circleId: String
    ): Response<PlacesResponseDto>

    @FormUrlEncoded
    @POST("v3/circles/{circleId}/members/{memberId}/request")
    suspend fun requestLocationUpdate(
        @Header("Authorization") authorization: String,
        @Path("circleId") circleId: String,
        @Path("memberId") memberId: String,
        @Field("type") type: String = "location"
    ): Response<LocationRequestResponseDto>

    @Headers("Content-Type: application/json")
    @PUT("v4/locations")
    suspend fun updateOwnLocation(
        @Header("Authorization") authorization: String,
        @Header("X-Usercontext") userContextBase64: String,
        @Header("X-Device-Id") deviceId: String,
        @Header("X-Request-Id") requestId: String
    ): Response<ResponseBody>
}
