package cn.edu.cqupt.better.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal interface SessionStore {
    suspend fun load(): Account?
    suspend fun save(account: Account?)
}

/** Encrypt the saved account with a non-exportable key. */
internal class AndroidSessionStore(context: Context, private val origin: String) : SessionStore {
    private val file = AtomicFile(File(context.noBackupFilesDir, "account.session"))

    private fun key(): SecretKey {
        val alias = "bettercqupt.account"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }

    override suspend fun load(): Account? = withContext(Dispatchers.IO) {
        val bytes = try { file.readFully() } catch (_: FileNotFoundException) { return@withContext null }
        SessionCipher.decrypt(bytes, key(), origin)
    }

    override suspend fun save(account: Account?) = withContext(Dispatchers.IO) {
        if (account == null) {
            file.delete()
            check(!file.baseFile.exists())
        } else {
            val encrypted = SessionCipher.encrypt(account, key(), origin)
            val out = file.startWrite()
            try {
                out.write(encrypted)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
    }
}

internal object SessionCipher {
    fun encrypt(account: Account, key: SecretKey, origin: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(origin.toByteArray())
        check(cipher.iv.size == 12)
        return cipher.iv + cipher.doFinal(account.toJson().toString().toByteArray())
    }

    fun decrypt(bytes: ByteArray, key: SecretKey, origin: String): Account {
        require(bytes.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(origin.toByteArray())
        return Account.fromJson(JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)))
    }
}
