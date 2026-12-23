package org.opencircle.network.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.opencircle.network.api.Life360ApiService
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

const val DEFAULT_LIFE360_BASE_URL = "https://api-cloudfront.life360.com/"
const val DEFAULT_LIFE360_LOCATION_URL = "https://location.life360.com/v4/locations"
const val DEFAULT_LIFE360_GPI2_INGEST_URL = "https://gpi2.life360.com/v1/ingest"

/**
 * Adds transparent OpenCircle headers without spoofing the proprietary Life360 app
 * and without ever logging Authorization headers or credentials.
 */
class OpenCircleHeadersInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val request = chain.request().newBuilder()
            .header("Accept", "application/json")
            .header("User-Agent", "OpenCircle-Android/0.1.6 (+https://opencircle.org)")
            .build()
        return chain.proceed(request)
    }
}

class Life360ServiceFactory(
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    fun create(baseUrl: String): Life360ApiService {
        val normalized = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        return Retrofit.Builder()
            .baseUrl(normalized)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(Life360ApiService::class.java)
    }
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(OpenCircleHeadersInterceptor())
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Provides
    @Singleton
    fun provideServiceFactory(okHttpClient: OkHttpClient, json: Json): Life360ServiceFactory =
        Life360ServiceFactory(okHttpClient, json)

    @Provides
    @Singleton
    fun provideDefaultLife360ApiService(factory: Life360ServiceFactory): Life360ApiService =
        factory.create(DEFAULT_LIFE360_BASE_URL)
}
