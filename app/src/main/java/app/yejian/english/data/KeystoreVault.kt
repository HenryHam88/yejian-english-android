package app.yejian.english.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import app.yejian.english.ai.config.CredentialVault
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore 保管密钥：密文存于独立 SharedPreferences（不在 Room，不进入整库备份、日志或诊断）。
 *
 * 中23：put/rebind/remove 一律 commit() 同步落盘并校验返回值（删密钥不再因进程被杀复活）；
 * 解密失败不再静默——记录 [lastError]、打日志（不含密钥内容）并回调 [errorListener] 供 UI 提示重新填写。
 */
class KeystoreVault(ctx: Context) : CredentialVault {
    private val prefs = ctx.getSharedPreferences("yejian_credentials", Context.MODE_PRIVATE)
    private val alias = "yejian-credential-key"
    @Volatile private var cachedKey: SecretKey? = null
    private val plain = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val missing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** 最近一次解密/落盘错误（不含密钥内容）；UI 可读它提示「密钥无法解密，请重新填写」。 */
    @Volatile var lastError: String? = null; private set
    /** 错误回调（ref, 原因）；AppState 可挂上做提示。 */
    @Volatile var errorListener: ((String, String) -> Unit)? = null

    private fun report(ref: String, msg: String, e: Throwable? = null) {
        lastError = msg
        Log.e("KeystoreVault", "credential $ref: $msg", e)
        runCatching { errorListener?.invoke(ref, msg) }
    }
    private fun key(): SecretKey = cachedKey ?: synchronized(this) { cachedKey ?: loadKey().also { cachedKey = it } }
    /** 后台预热：提前解密所有已保存的密钥，点词 / 测试连接时不再碰 Keystore。 */
    fun warm() { prefs.all.keys.filter { it.startsWith("s:") }.forEach { get(it.removePrefix("s:")) } }
    private fun loadKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)

    private fun commitOrThrow(ref: String, editor: android.content.SharedPreferences.Editor, what: String) {
        if (!editor.commit()) {
            report(ref, "$what 落盘失败")
            throw IllegalStateException("密钥$what 落盘失败，请重试")
        }
    }

    override fun put(ref: String, secret: String, boundHost: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        // boundHost 作为 AES-GCM AAD：篡改 prefs 里的绑定主机（h:$ref）会导致解密认证失败。
        c.updateAAD(boundHost.toByteArray(Charsets.UTF_8))
        commitOrThrow(ref, prefs.edit()
            .putString("s:$ref", "v2:" + b64(c.iv) + ":" + b64(c.doFinal(secret.toByteArray())))
            .putString("h:$ref", boundHost), "保存")
        plain[ref] = secret; missing.remove(ref); lastError = null
    }
    override fun get(ref: String): String? {
        plain[ref]?.let { return it }
        if (ref in missing) return null
        val stored = prefs.getString("s:$ref", null)
        if (stored == null) { missing.add(ref); return null }
        val r = try {
            Cipher.getInstance("AES/GCM/NoPadding").let { c ->
                if (stored.startsWith("v2:")) {
                    // v2：boundHost 绑定在 AAD 里，用当前 prefs 里的 h:$ref 参与解密认证。
                    val parts = stored.removePrefix("v2:").split(":")
                    require(parts.size == 2) { "密文格式损坏" }
                    c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, unb64(parts[0])))
                    c.updateAAD((prefs.getString("h:$ref", null) ?: "").toByteArray(Charsets.UTF_8))
                    String(c.doFinal(unb64(parts[1])))
                } else {
                    // 老格式（无 AAD）保留兼容解密路径。
                    val parts = stored.split(":")
                    require(parts.size == 2) { "密文格式损坏" }
                    c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, unb64(parts[0])))
                    String(c.doFinal(unb64(parts[1])))
                }
            }
        } catch (e: Exception) {
            // 解密失败上报不静默：不缓存为 missing（下次仍重试），UI 凭 lastError/errorListener 提示重填。
            report(ref, "已保存的密钥无法解密（Keystore 密钥可能已失效），请重新填写", e)
            return null
        }
        plain[ref] = r
        return r
    }
    override fun boundHost(ref: String) = prefs.getString("h:$ref", null)
    override fun rebind(ref: String, host: String) {
        // v2 密文把 boundHost 作为 AAD，单纯改 h:$ref 会让密文解不开；有密文时用新 host 重新加密落盘。
        val secret = plain[ref] ?: get(ref)
        if (secret == null) {
            commitOrThrow(ref, prefs.edit().putString("h:$ref", host), "绑定更新")
        } else {
            put(ref, secret, host)
        }
    }
    override fun remove(ref: String) {
        commitOrThrow(ref, prefs.edit().remove("s:$ref").remove("h:$ref"), "删除")
        plain.remove(ref); missing.add(ref)
    }
}
