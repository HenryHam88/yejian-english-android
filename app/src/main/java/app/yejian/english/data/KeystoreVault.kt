package app.yejian.english.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.yejian.english.ai.config.CredentialVault
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Android Keystore 保管密钥：密文存于独立 SharedPreferences（不在 Room，不进入整库备份、日志或诊断）。 */
class KeystoreVault(ctx: Context) : CredentialVault {
    private val prefs = ctx.getSharedPreferences("yejian_credentials", Context.MODE_PRIVATE)
    private val alias = "yejian-credential-key"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
    override fun put(ref: String, secret: String, boundHost: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        prefs.edit().putString("s:$ref", b64(c.iv) + ":" + b64(c.doFinal(secret.toByteArray()))).putString("h:$ref", boundHost).apply()
    }
    override fun get(ref: String): String? = prefs.getString("s:$ref", null)?.let { v -> runCatching {
        val (iv, ct) = v.split(":"); val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, unb64(iv))) }
        String(c.doFinal(unb64(ct))) }.getOrNull() }
    override fun boundHost(ref: String) = prefs.getString("h:$ref", null)
    override fun rebind(ref: String, host: String) { prefs.edit().putString("h:$ref", host).apply() }
    override fun remove(ref: String) { prefs.edit().remove("s:$ref").remove("h:$ref").apply() }
}
