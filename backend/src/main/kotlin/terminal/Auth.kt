package terminal

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private val random = SecureRandom()
internal fun nonce(): String = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
internal fun digest(text: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

internal fun secretsEqual(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
private fun verifier(password: String, salt: ByteArray): ByteArray {
    val spec = PBEKeySpec(password.toCharArray(),salt,310_000,256)
    return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
}

data class DeviceSession(val id: String, val label: String, val createdAt: Long, val expiresAt: Long)

class Account(private val store: Store, username: String, initialPassword: () -> String?) {
    init {
        store.write { c ->
            if (c.query("SELECT id FROM account") { it.getInt(1) }.isEmpty()) {
                val password = initialPassword()
                require(username.isNotBlank() && password != null && password.length in 12..1024) {
                    "首次启动请通过 ADMIN_PASSWORD_FILE 设置至少 12 个字符的管理密码"
                }
                val salt = ByteArray(16).also(random::nextBytes)
                c.execute("INSERT INTO account VALUES(1,?,?,?)",username,salt,verifier(password,salt))
            }
        }
    }

    fun login(username: String, password: String, web: Boolean, label: String): String? {
        if (password.length !in 1..1024) return null
        val (name,salt,hash) = store.read { c -> c.query("SELECT username,salt,verifier FROM account WHERE id=1") {
            Triple(it.getString(1),it.getBytes(2),it.getBytes(3))
        }.single() }
        if (!MessageDigest.isEqual(hash,verifier(password,salt)) || name != username) return null
        val token = nonce()
        val now = System.currentTimeMillis()
        store.write { c ->
            c.execute("DELETE FROM sessions WHERE expiresAt<=?",now)
            c.execute("INSERT INTO sessions VALUES(?,?,?,?,?)",digest(token),if(web) "web" else "device",label.take(100),
                now,now + if(web) 12 * 3600_000L else 180 * 86_400_000L)
        }
        return token
    }

    fun valid(token: String?, web: Boolean): Boolean {
        if (token == null || token.length != 43) return false
        return store.read { c -> c.query("SELECT 1 FROM sessions WHERE digest=? AND kind=? AND expiresAt>?",
            digest(token),if(web) "web" else "device",System.currentTimeMillis()) { true }.isNotEmpty() }
    }

    fun logout(token: String) { store.write { it.execute("DELETE FROM sessions WHERE digest=?",digest(token)) } }
    fun devices(): List<DeviceSession> = store.read { c -> c.query("SELECT * FROM sessions WHERE kind='device' AND expiresAt>? ORDER BY createdAt DESC",
        System.currentTimeMillis()) { DeviceSession(it.getString("digest"),it.getString("label"),it.getLong("createdAt"),it.getLong("expiresAt")) } }
    fun revokeDevice(id: String) { store.write { it.execute("DELETE FROM sessions WHERE digest=? AND kind='device'",id) } }
}
