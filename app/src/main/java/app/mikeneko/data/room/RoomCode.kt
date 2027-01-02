package app.mikeneko.data.room

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Le code d'une salle « Écouter ensemble » (4.18.0) : 12 signes qu'on ne confond pas (ni 0/O, ni 1/I), écrits K7QX-M2PA-9DTE.
 * L'idée et la forme viennent d'InterTune (GPL-3.0).
 */
object RoomCode {
    private const val SIGNS = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    const val LENGTH = 12
    const val LINK = "miketune://ensemble/"

    fun fresh(random: SecureRandom = SecureRandom()): String = String(CharArray(LENGTH) { SIGNS[random.nextInt(SIGNS.length)] })

    /** Ce qui a été tapé, collé ou lu dans un QR code (le code, le lien, ou tout le message d'invitation) ; null : pas de code dedans. */
    fun read(text: String): String? {
        val upper = text.uppercase()
        // (d'abord après le lien : le reste du message pourrait contenir un mot qui ressemble à un code)
        val from = upper.indexOf(LINK.uppercase())
        if (from >= 0) return bare(upper.substring(from + LINK.length).takeWhile { it.isLetterOrDigit() || it == '-' })
        bare(upper)?.let { return it }
        return GROUPED.find(upper)?.value?.let(::bare)
    }

    private val GROUPED = Regex("(?<![A-Z0-9])[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}(?![A-Z0-9])")

    private fun bare(text: String): String? = typed(text).takeIf { it.length == LENGTH && typed(text, all = true).length == LENGTH }

    /** Les signes d'un code en train d'être tapé. [all] : sans s'arrêter à la longueur d'un code. */
    fun typed(text: String, all: Boolean = false): String = text.uppercase().filter { it in SIGNS }.let { if (all) it else it.take(LENGTH) }

    fun shown(code: String): String = code.chunked(4).joinToString("-")

    fun link(code: String): String = LINK + shown(code)
}

/**
 * Ce qui part sur les relais : du texte chiffré (AES-256-GCM) que seuls ceux qui ont le code peuvent lire. La clé ET l'étiquette
 * de la salle sortent du même calcul volontairement lent : voir l'étiquette n'aide pas à deviner le code. La clé publique de
 * l'expéditeur est scellée avec : un relais ne peut pas attribuer un message à quelqu'un d'autre.
 */
class RoomSeal private constructor(private val key: ByteArray, val tag: String) {
    private val random = SecureRandom()

    fun seal(text: String, sender: String): String {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        return Base64.getEncoder().encodeToString(nonce + cipher(Cipher.ENCRYPT_MODE, nonce, sender).doFinal(text.toByteArray()))
    }

    /** null : pas de cette salle, abîmé, ou d'un autre expéditeur. */
    fun open(sealed: String, sender: String): String? = runCatching {
        if (sealed.length > MAX_TEXT) return null
        val all = Base64.getDecoder().decode(sealed)
        String(cipher(Cipher.DECRYPT_MODE, all.copyOf(NONCE), sender).doFinal(all, NONCE, all.size - NONCE))
    }.getOrNull()

    private fun cipher(mode: Int, nonce: ByteArray, sender: String) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        updateAAD(sender.toByteArray())
    }

    companion object {
        private const val NONCE = 12
        private const val ROUNDS = 100_000
        const val MAX_TEXT = 40_000

        /** Lent (une fraction de seconde) : hors du fil principal. */
        fun of(code: String): RoomSeal {
            val made = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(code.toCharArray(), "miketune ensemble 1".toByteArray(), ROUNDS, 384)).encoded
            return RoomSeal(made.copyOf(32), made.copyOfRange(32, 48).hex())
        }
    }
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
internal fun String.unhex(): ByteArray = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
