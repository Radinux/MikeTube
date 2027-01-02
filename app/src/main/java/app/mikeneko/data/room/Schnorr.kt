package app.mikeneko.data.room

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * La signature que demandent les relais Nostr (BIP-340, sur secp256k1). Elle ne protège rien ici (le contenu est déjà chiffré,
 * et la clé est tirée au hasard à chaque salle) : sans elle, un relais refuse le message.
 */
internal object Schnorr {
    private val P = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)
    private val N = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val G = Point(
        BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16),
        BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16),
        BigInteger.ONE,
    )

    /** En coordonnées jacobiennes : une seule division, à la fin. z = 0 : le point à l'infini. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger)

    private fun BigInteger.p() = mod(P)

    private fun double(a: Point): Point {
        if (a.z.signum() == 0) return a
        val yy = (a.y * a.y).p()
        val s = (a.x * yy).shiftLeft(2).p()
        val m = (a.x * a.x * BigInteger.valueOf(3)).p()
        val x = (m * m - s.shiftLeft(1)).p()
        return Point(x, (m * (s - x) - (yy * yy).shiftLeft(3)).p(), (a.y * a.z).shiftLeft(1).p())
    }

    private fun add(a: Point, b: Point): Point {
        if (a.z.signum() == 0) return b
        if (b.z.signum() == 0) return a
        val za = (a.z * a.z).p()
        val zb = (b.z * b.z).p()
        val ua = (a.x * zb).p()
        val ub = (b.x * za).p()
        val sa = (a.y * zb * b.z).p()
        val sb = (b.y * za * a.z).p()
        if (ua == ub) return if (sa == sb) double(a) else Point(BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        val h = (ub - ua).p()
        val r = (sb - sa).p()
        val hh = (h * h).p()
        val hhh = (hh * h).p()
        val v = (ua * hh).p()
        val x = (r * r - hhh - v.shiftLeft(1)).p()
        return Point(x, (r * (v - x) - sa * hhh).p(), (h * a.z * b.z).p())
    }

    /** [k] fois le point de base : (x, y pair ?). */
    private fun times(k: BigInteger): Pair<BigInteger, Boolean> {
        var sum = Point(BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        for (bit in k.bitLength() - 1 downTo 0) {
            sum = double(sum)
            if (k.testBit(bit)) sum = add(sum, G)
        }
        val inverse = sum.z.modInverse(P)
        val square = (inverse * inverse).p()
        return (sum.x * square).p() to !(sum.y * square * inverse).p().testBit(0)
    }

    private fun BigInteger.bytes(): ByteArray = toByteArray().let { raw -> if (raw.size >= 32) raw.copyOfRange(raw.size - 32, raw.size) else ByteArray(32 - raw.size) + raw }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private fun tagged(tag: String, vararg parts: ByteArray): ByteArray {
        val name = sha256(tag.toByteArray())
        return MessageDigest.getInstance("SHA-256").apply { update(name); update(name); parts.forEach(::update) }.digest()
    }

    /** Une identité le temps d'une salle. */
    class Key(secret: BigInteger) {
        constructor() : this(generateSequence { BigInteger(256, SecureRandom()) }.first { it.signum() > 0 && it < N })

        private val d: BigInteger
        private val x: ByteArray
        /** La clé publique, en hexadécimal. */
        val public: String

        init {
            val (px, even) = times(secret)
            d = if (even) secret else N - secret
            x = px.bytes()
            public = x.hex()
        }

        fun sign(message: ByteArray, extra: ByteArray = ByteArray(32).also(SecureRandom()::nextBytes)): ByteArray {
            val mask = tagged("BIP0340/aux", extra)
            val t = d.bytes().let { own -> ByteArray(32) { (own[it].toInt() xor mask[it].toInt()).toByte() } }
            val k0 = BigInteger(1, tagged("BIP0340/nonce", t, x, message)).mod(N)
            val (rx, even) = times(k0)
            val k = if (even) k0 else N - k0
            val r = rx.bytes()
            val e = BigInteger(1, tagged("BIP0340/challenge", r, x, message)).mod(N)
            return r + (k + e * d).mod(N).bytes()
        }
    }
}
