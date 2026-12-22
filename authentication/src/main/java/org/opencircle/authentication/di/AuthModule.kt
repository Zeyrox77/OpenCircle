package org.opencircle.authentication.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.opencircle.authentication.crypto.AndroidKeystoreCipher
import org.opencircle.authentication.crypto.CipherEngine
import org.opencircle.authentication.store.CredentialBackingStore
import org.opencircle.authentication.store.SharedPrefsBackingStore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthModule {
    @Binds
    @Singleton
    abstract fun bindCipherEngine(impl: AndroidKeystoreCipher): CipherEngine

    @Binds
    @Singleton
    abstract fun bindBackingStore(impl: SharedPrefsBackingStore): CredentialBackingStore
}
