package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.github.k1rakishou.chan.Chan
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The PKC signing key is kept encrypted with an Android Keystore key. */
internal object FiveChanIdentity {
  private const val alias = "kuroba_5chan_signer"
  private val preferences get() = Chan.getComponent().application.getSharedPreferences(alias, Context.MODE_PRIVATE)

  private fun key(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
      init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
    }.generateKey()
  }

  @Synchronized fun read(slot: String = "key"): String? {
    val value = preferences.getString(slot, null) ?: return null
    val bytes = Base64.decode(value, Base64.NO_WRAP)
    require(bytes.size > 12) { "Invalid stored 5chan identity" }
    return Cipher.getInstance("AES/GCM/NoPadding").run {
      init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
      doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }
  }

  @Synchronized fun save(privateKey: String, slot: String = "key") {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
    val bytes = cipher.iv + cipher.doFinal(privateKey.toByteArray(Charsets.UTF_8))
    check(preferences.edit().putString(slot, Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()) {
      "Could not save 5chan identity"
    }
  }

  @Synchronized fun remove(slot: String) {
    check(preferences.edit().remove(slot).commit()) { "Could not remove 5chan identity" }
  }
}
