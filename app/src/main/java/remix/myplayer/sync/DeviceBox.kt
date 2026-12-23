@file:Suppress("DEPRECATION")

package remix.myplayer.sync

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.security.auth.x500.X500Principal

internal interface SecretBox {
  fun seal(secret: String): ByteArray
  fun open(data: ByteArray): String
}

/** Only the fixed-size bearer token goes into the box. Never export the device key. */
internal class DeviceBox(private val context: Context) : SecretBox {
  private val store by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }
  private val alias = "aplayer.librarySync"
  private val legacy = "$alias.legacy"

  override fun seal(secret: String): ByteArray {
    if (Build.VERSION.SDK_INT < 23) return byteArrayOf(1) + legacyCipher(true).doFinal(secret.toByteArray())
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, aesKey(true))
    require(cipher.iv.size == 12)
    return byteArrayOf(2) + cipher.iv + cipher.doFinal(secret.toByteArray())
  }

  override fun open(data: ByteArray): String {
    if (data.first().toInt() == 1) return legacyCipher(false).doFinal(data, 1, data.size - 1).decodeToString()
    require(data.first().toInt() == 2 && data.size > 13 && Build.VERSION.SDK_INT >= 23)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, aesKey(false), GCMParameterSpec(128, data, 1, 12))
    return cipher.doFinal(data, 13, data.size - 13).decodeToString()
  }

  @RequiresApi(23)
  private fun aesKey(create: Boolean): SecretKey {
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    check(create)
    val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
      init(spec)
      generateKey()
    }
  }

  // Android 5.x has no AndroidKeyStore AES support. Continue to read this entry after OS upgrades.
  private fun legacyCipher(encrypt: Boolean): Cipher {
    if (encrypt && !store.containsAlias(legacy)) {
      val start = Calendar.getInstance()
      val end = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
      val spec = KeyPairGeneratorSpec.Builder(context).setAlias(legacy).setKeySize(2048)
        .setSubject(X500Principal("CN=APlayer")).setSerialNumber(BigInteger.ONE)
        .setStartDate(start.time).setEndDate(end.time).build()
      KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply {
        initialize(spec)
        generateKeyPair()
      }
    }
    return Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
      if (encrypt) init(Cipher.ENCRYPT_MODE, store.getCertificate(legacy).publicKey)
      else init(Cipher.DECRYPT_MODE, store.getKey(legacy, null))
    }
  }
}
