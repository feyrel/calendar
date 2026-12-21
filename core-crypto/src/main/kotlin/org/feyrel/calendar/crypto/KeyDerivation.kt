package org.feyrel.calendar.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Key derivation and separation primitives for the encrypted sync vault.
 *
 * - Argon2id (Bouncy Castle) derives a 256-bit Master Key from a user passphrase.
 * - HKDF-SHA256 (RFC 5869) derives purpose-bound subkeys so the Master Key is never
 *   used directly for AES-GCM, and so sibling apps sharing one storage account cannot
 *   cross-decrypt envelopes.
 */
object KeyDerivation {

    const val APP_NAMESPACE: String = "feyrel-calendar"

    /** Argon2id profile. Bounds are enforced on read so a hostile vault.json cannot force DoS. */
    data class Argon2Profile(
        val memoryKiB: Int,
        val iterations: Int,
        val parallelism: Int,
        val outputBytes: Int = 32,
    ) {
        fun validate() {
            require(outputBytes == 32) { "Argon2id output must be 256 bits" }
            require(memoryKiB in MIN_MEMORY_KIB..MAX_MEMORY_KIB) {
                "Argon2id memory must be ${MIN_MEMORY_KIB}..${MAX_MEMORY_KIB} KiB"
            }
            require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
                "Argon2id iterations must be ${MIN_ITERATIONS}..${MAX_ITERATIONS}"
            }
            require(parallelism in MIN_PARALLELISM..MAX_PARALLELISM) {
                "Argon2id parallelism must be ${MIN_PARALLELISM}..${MAX_PARALLELISM}"
            }
        }
    }

    const val MIN_MEMORY_KIB = 8192
    const val MAX_MEMORY_KIB = 262144
    const val MIN_ITERATIONS = 1
    const val MAX_ITERATIONS = 20
    const val MIN_PARALLELISM = 1
    const val MAX_PARALLELISM = 8

    val DEFAULT_PROFILE = Argon2Profile(
        memoryKiB = 32768,
        iterations = 3,
        parallelism = 1,
    )

    /** Weaker profile used ONLY by fast unit/integration tests; never shipped as a default. */
    val TEST_PROFILE = Argon2Profile(memoryKiB = 8192, iterations = 1, parallelism = 1)

    private val random = SecureRandom()

    fun randomBytes(count: Int): ByteArray {
        val out = ByteArray(count)
        random.nextBytes(out)
        return out
    }

    fun randomSalt(): ByteArray = randomBytes(16)

    fun deriveMasterKey(passphrase: CharArray, salt: ByteArray, profile: Argon2Profile): ByteArray {
        profile.validate()
        require(salt.size >= 8) { "Argon2id salt must be at least 8 bytes" }
        val builder = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(profile.memoryKiB)
            .withIterations(profile.iterations)
            .withParallelism(profile.parallelism)
            .withSalt(salt)
        val gen = Argon2BytesGenerator()
        gen.init(builder.build())
        val out = ByteArray(profile.outputBytes)
        gen.generateBytes(passphrase, out)
        return out
    }

    /** RFC 5869 HKDF-SHA256. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, outputBytes: Int): ByteArray {
        require(outputBytes in 1..(255 * 32)) { "HKDF output length out of range" }
        // Extract
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        // Expand
        val out = ByteArray(outputBytes)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < outputBytes) {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val n = minOf(32, outputBytes - offset)
            System.arraycopy(t, 0, out, offset, n)
            offset += n
            counter++
        }
        java.util.Arrays.fill(prk, 0)
        java.util.Arrays.fill(t, 0)
        return out
    }

    fun subkey(
        masterKey: ByteArray,
        vaultId: String,
        purpose: String,
        namespace: String = APP_NAMESPACE,
    ): ByteArray {
        val info = "$namespace:v1:$purpose".toByteArray(Charsets.UTF_8)
        val salt = vaultId.toByteArray(Charsets.UTF_8)
        return hkdfSha256(masterKey, salt, info, 32)
    }

    fun b64Encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun b64Decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
}
