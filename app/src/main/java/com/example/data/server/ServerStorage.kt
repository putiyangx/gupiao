package com.example.data.server

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal val serverMoshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

internal class ServerSessionStore(context: Context) {
    private val credentials = AtomicFile(File(context.noBackupFilesDir, "server-session-v1"))
    private val adapter = serverMoshi.adapter(ServerSession::class.java)
    private val cacheRoot = File(context.noBackupFilesDir, "server-snapshots-v1")

    fun load(): ServerSession? {
        return try {
            val encrypted = credentials.readFully()
            if (encrypted.size <= IV_BYTES) return null
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encrypted.copyOf(IV_BYTES)))
            val clear = cipher.doFinal(encrypted, IV_BYTES, encrypted.size - IV_BYTES)
            adapter.fromJson(clear.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    fun save(session: ServerSession) {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == IV_BYTES)
        val encrypted = cipher.doFinal(adapter.toJson(session).toByteArray())
        credentials.writeBytes(cipher.iv + encrypted)
    }

    fun clearCredentials() = credentials.delete()

    fun cacheFor(session: ServerSession): ServerSnapshotCache {
        val namespace = sha256("${session.endpoint}\n${session.username}\n${session.scopeId}")
        return ServerSnapshotCache(File(cacheRoot, namespace))
    }

    fun clearOrphanedSnapshots() {
        cacheRoot.deleteRecursively()
    }

    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keystore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "gupiao-server-session-v1"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

internal class ServerSnapshotCache(private val directory: File) {
    private var active = true

    @Synchronized
    fun read(key: String): ServerRead<String>? {
        if (!active) return null
        return try {
            val text = file(key).readFully().toString(Charsets.UTF_8)
            val asOf = text.substringBefore('\n').toLongOrNull() ?: return null
            ServerRead(text.substringAfter('\n'), asOf, isStale = true)
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun write(key: String, data: ServerRead<String>) {
        if (!active) return
        try {
            directory.mkdirs()
            file(key).writeBytes("${data.asOf}\n${data.value}".toByteArray())
            val files = directory.listFiles { file -> file.name.startsWith("market-") }.orEmpty()
            if (files.size > MAX_ENTRIES) {
                files.sortedBy(File::lastModified).take(files.size - MAX_ENTRIES).forEach(File::delete)
            }
        } catch (_: IOException) {
            // A device storage failure does not invalidate the fresh server response.
        }
    }

    @Synchronized
    fun clear() {
        active = false
        directory.deleteRecursively()
    }

    private fun file(key: String): AtomicFile {
        val prefix = if (key.startsWith("/api/v1/market/")) "market-" else "snapshot-"
        return AtomicFile(File(directory, prefix + sha256(key)))
    }

    private companion object {
        const val MAX_ENTRIES = 64
    }
}

private fun AtomicFile.writeBytes(data: ByteArray) {
    val stream = startWrite()
    try {
        stream.write(data)
        finishWrite(stream)
    } catch (e: Exception) {
        failWrite(stream)
        throw e
    }
}

private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
