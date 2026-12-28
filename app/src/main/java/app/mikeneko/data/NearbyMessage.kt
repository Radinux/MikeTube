package app.mikeneko.data

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Les paquets de [NearbyPlay] (4.12.0), les mêmes dans `linux/core/src/remote.rs` : un texte JSON chiffré (AES-256-GCM, clé tirée
 * de l'identifiant du compte), dans un enregistrement de la forme d'une annonce mDNS : les pare-feu les laissent passer.
 */
internal object PlayPacket {
    private const val NONCE = 12
    /** Une réponse mDNS avec un enregistrement TXT, à ne pas garder (durée 0) : son début, jusqu'à la longueur. */
    private val HEAD = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0, 13) + "mikeneko-play".toByteArray() + 5 + "local".toByteArray() +
        byteArrayOf(0, 0, 16, 0, 1, 0, 0, 0, 0)

    fun key(account: String): ByteArray = MessageDigest.getInstance("SHA-256").digest("mikeneko play 1 $account".toByteArray())

    fun write(key: ByteArray, text: String, nonce: ByteArray = ByteArray(NONCE).also(SecureRandom()::nextBytes)): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val sealed = nonce + cipher.doFinal(text.toByteArray())
        val out = ByteArrayOutputStream()
        out.write(HEAD)
        val texts = sealed.toList().chunked(255)
        val length = sealed.size + texts.size
        out.write(length shr 8)
        out.write(length and 0xFF)
        texts.forEach { out.write(it.size); out.write(it.toByteArray()) }
        return out.toByteArray()
    }

    /** Le numéro (tiré au hasard, jamais deux fois le même) et le texte ; null : pas pour nous, ou abîmé. */
    fun read(key: ByteArray, packet: ByteArray): Pair<String, String>? {
        if (packet.size < HEAD.size + 2 || !packet.copyOf(HEAD.size).contentEquals(HEAD)) return null
        val sealed = ByteArrayOutputStream()
        var at = HEAD.size + 2
        while (at < packet.size) {
            val length = packet[at].toInt() and 0xFF
            if (at + 1 + length > packet.size) return null
            sealed.write(packet, at + 1, length)
            at += 1 + length
        }
        val bytes = sealed.toByteArray()
        if (bytes.size <= NONCE) return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 0, NONCE))
            val text = String(cipher.doFinal(bytes, NONCE, bytes.size - NONCE))
            bytes.copyOf(NONCE).joinToString("") { "%02x".format(it) } to text
        }.getOrNull()
    }

    /** Un long texte (la file d'attente) : compressé, en morceaux qui tiennent chacun dans un paquet. */
    fun split(text: String, size: Int = 720): List<String> {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(text.toByteArray())
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray().toList().chunked(size).map { Base64.getEncoder().encodeToString(it.toByteArray()) }
    }

    fun join(parts: List<String>): String? = runCatching {
        val inflater = Inflater()
        val all = ByteArrayOutputStream()
        parts.forEach { all.write(Base64.getDecoder().decode(it)) }
        inflater.setInput(all.toByteArray())
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!inflater.finished()) {
            val read = inflater.inflate(buffer)
            if (read == 0 || out.size() > 1_000_000) return null
            out.write(buffer, 0, read)
        }
        inflater.end()
        String(out.toByteArray())
    }.getOrNull()
}
