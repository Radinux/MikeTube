package app.mikeneko.cast

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Ouvrir MikeTune sur une TV Google / Android TV où il est fermé (4.15.0), par le protocole de sa télécommande
 * (« Android TV Remote » v2 : le port 6467 pour se lier, le 6466 pour commander). Sans ça, il ne restait que le lecteur
 * Cast générique. La première fois, la TV affiche un code à taper ici ; ensuite elle reconnaît ce téléphone.
 *
 * Des messages protobuf, chacun précédé de sa longueur, dans du TLS où chaque côté montre son certificat.
 */
object TvOpener {
    /** Le lien que MikeTune reçoit sur la TV (tune/AndroidManifest.xml) : il l'ouvre, rien de plus. */
    const val LINK = "miketune://open"
    private const val PREFS = "tele"

    enum class Result { Opened, NeedsCode, Unreachable }

    /** Demande à la TV d'ouvrir MikeTune. */
    suspend fun open(context: Context, device: CastDevice): Result = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val known = prefs.getString("tv_" + device.id, null)
        if (!TvRemoteLink.answers(device.host)) return@withContext Result.Unreachable
        if (known == null) return@withContext Result.NeedsCode
        runCatching { TvRemoteLink.launch(device.host, identity(context), known, LINK) }.fold(
            { Result.Opened },
            // Pas de réponse à temps, ou refusés : la TV a oublié ce téléphone (ou elle a été remise à zéro)
            { e -> if (e is ConnectException || e is SocketTimeoutException) Result.Unreachable else Result.NeedsCode },
        )
    }

    /** Fait afficher le code par la TV ; null si elle ne répond pas. À fermer. */
    suspend fun askCode(context: Context, device: CastDevice): TvRemoteLink.Pairing? = withContext(Dispatchers.IO) {
        runCatching { TvRemoteLink.Pairing(device.host, identity(context), "MikeTune") }.getOrNull()
    }

    /** Le code tapé : faux s'il n'est pas le bon. */
    suspend fun pair(context: Context, device: CastDevice, pairing: TvRemoteLink.Pairing, code: String): Boolean = withContext(Dispatchers.IO) {
        val tv = pairing.finish(code) ?: return@withContext false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("tv_" + device.id, tv).apply()
        true
    }

    /** La clé de ce téléphone, faite la première fois. */
    @Synchronized
    private fun identity(context: Context): TvIdentity {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("cle", null)?.let { saved -> runCatching { TvIdentity.read(saved) }.getOrNull()?.let { return it } }
        return TvIdentity.create().also { prefs.edit().putString("cle", it.write()).apply() }
    }
}

/** Une clé et son certificat, signé par elle-même : la TV reconnaît ce téléphone à lui. */
class TvIdentity(val key: PrivateKey, val certificate: X509Certificate) {
    fun write(): String = Base64.getEncoder().run { encodeToString(key.encoded) + " " + encodeToString(certificate.encoded) }

    companion object {
        fun read(saved: String): TvIdentity {
            val (key, certificate) = saved.split(' ').map { Base64.getDecoder().decode(it) }
            return TvIdentity(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(key)), certificate(certificate))
        }

        fun create(): TvIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            return TvIdentity(pair.private, certificate(selfSigned(pair.private, pair.public)))
        }

        private fun certificate(der: ByteArray) = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

        /** Android n'a rien pour en faire un hors de son coffre : écrit à la main (DER), le strict nécessaire. */
        private fun selfSigned(key: PrivateKey, public: PublicKey): ByteArray {
            fun der(tag: Int, vararg parts: ByteArray): ByteArray {
                val body = parts.fold(ByteArray(0), ByteArray::plus)
                val size = if (body.size < 128) byteArrayOf(body.size.toByte())
                else BigInteger.valueOf(body.size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray().let { byteArrayOf((0x80 or it.size).toByte()) + it }
                return byteArrayOf(tag.toByte()) + size + body
            }
            fun oid(vararg bytes: Int) = der(0x06, ByteArray(bytes.size) { bytes[it].toByte() })
            val sha256WithRsa = der(0x30, oid(0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x0B), der(0x05))
            val name = der(0x30, der(0x31, der(0x30, oid(0x55, 0x04, 0x03), der(0x0C, "MikeTune".toByteArray()))))
            val content = der(
                0x30,
                der(0xA0, der(0x02, byteArrayOf(2))), // (version 3)
                der(0x02, BigInteger.valueOf(System.currentTimeMillis()).toByteArray()),
                sha256WithRsa,
                name,
                der(0x30, der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231235959Z".toByteArray())),
                name,
                public.encoded,
            )
            val signature = Signature.getInstance("SHA256withRSA").apply { initSign(key); update(content) }.sign()
            return der(0x30, content, sha256WithRsa, der(0x03, byteArrayOf(0), signature))
        }
    }
}

/** Le protocole lui-même, sans rien d'Android (testé sur ordinateur). */
object TvRemoteLink {
    private const val PAIR_PORT = 6467
    private const val COMMAND_PORT = 6466
    private const val CONNECT_MS = 3_000
    /** Ce qu'on sait faire : répondre aux « toujours là ? », les touches, l'allumer, ouvrir un lien. */
    private const val FEATURES = 1 or 2 or 32 or 512
    private const val KEY_WAKEUP = 224L

    /** Il y a une TV avec une télécommande réseau à cette adresse. */
    fun answers(host: String): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress(host, PAIR_PORT), CONNECT_MS) } }.isSuccess

    fun fingerprint(certificate: X509Certificate): String = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

    /** [tv] : l'empreinte attendue ; null pour se lier (le code, lui, prouve que c'est bien elle). */
    private fun connect(host: String, port: Int, identity: TvIdentity, tv: String?): SSLSocket {
        val none = CharArray(0)
        val store = KeyStore.getInstance("PKCS12").apply { load(null, none); setKeyEntry("a", identity.key, none, arrayOf(identity.certificate)) }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, none) }
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                if (tv != null && fingerprint(chain[0]) != tv) throw CertificateException("une autre TV")
            }
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_MS)
            plain.soTimeout = 10_000
            val tls = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(trust), null) }
            return (tls.socketFactory.createSocket(plain, host, port, true) as SSLSocket).apply { startHandshake() }
        } catch (e: Exception) {
            plain.close()
            throw e
        }
    }

    /** Ouvre [link] sur la TV (et l'allume si elle est en veille). SSLException : elle ne nous connaît pas. */
    fun launch(host: String, identity: TvIdentity, tv: String, link: String) {
        connect(host, COMMAND_PORT, identity, tv).use { socket ->
            val until = System.nanoTime() + 10_000_000_000
            while (System.nanoTime() < until) {
                val message = Proto.read(socket.inputStream) ?: throw IOException("fermé")
                val configure = message.bytes(1)
                val ping = message.bytes(8)
                val start = message.bytes(40)
                when {
                    configure != null -> {
                        val features = FEATURES and (Proto.parse(configure).number(1) ?: 0L).toInt()
                        val about = Proto().number(3, 1).text(4, "1").text(5, "atvremote").text(6, "1.0.0")
                        Proto().message(1, Proto().number(1, features.toLong()).message(2, about)).send(socket)
                    }
                    message.bytes(2) != null -> Proto().message(2, Proto().number(1, FEATURES.toLong())).send(socket)
                    ping != null -> Proto().message(9, Proto().number(1, Proto.parse(ping).number(1) ?: 0L)).send(socket)
                    start != null -> {
                        if ((Proto.parse(start).number(1) ?: 0L) == 0L) {
                            Proto().message(10, Proto().number(1, KEY_WAKEUP).number(2, 3)).send(socket) // (un appui court)
                            Thread.sleep(1_500)
                        }
                        Proto().message(90, Proto().text(1, link)).send(socket)
                        Thread.sleep(600) // (fermée trop tôt, la demande se perdrait)
                        return
                    }
                }
            }
            throw IOException("pas prête")
        }
    }

    /** La TV affiche un code tant que ceci est ouvert. */
    class Pairing(host: String, private val identity: TvIdentity, name: String) : Closeable {
        private val socket = connect(host, PAIR_PORT, identity, null)
        private val tv = socket.session.peerCertificates[0] as X509Certificate

        init {
            try {
                val hexadecimal = Proto().number(1, 3).number(2, 6) // (six caractères de 0 à F)
                ask(10, Proto().text(1, "atvremote").text(2, name), 11)
                ask(20, Proto().message(1, hexadecimal).number(3, 1), 20)
                ask(30, Proto().message(1, hexadecimal).number(2, 1), 31)
            } catch (e: Exception) {
                close()
                throw e
            }
        }

        private fun ask(field: Int, content: Proto, answer: Int) {
            Proto().number(1, 2).number(2, 200).message(field, content).send(socket)
            val said = Proto.read(socket.inputStream) ?: throw IOException("fermé")
            if (said.number(2) != 200L || said.bytes(answer) == null) throw IOException("refusé")
        }

        /** L'empreinte de la TV, à garder ; null : ce n'est pas le code affiché (on peut en retaper un). */
        fun finish(code: String): String? {
            val secret = secret(code, identity.certificate.publicKey as RSAPublicKey, tv.publicKey as RSAPublicKey) ?: return null
            ask(40, Proto().bytes(1, secret), 41)
            return fingerprint(tv)
        }

        override fun close() = runCatching { socket.close() }.let { }
    }

    /** Les deux clés et la fin du code, mélangées ; le début du code dit si le compte est bon. */
    internal fun secret(code: String, phone: RSAPublicKey, tv: RSAPublicKey): ByteArray? {
        if (code.length != 6) return null
        val bytes = code.chunked(2).map { (it.toIntOrNull(16) ?: return null).toByte() }.toByteArray()
        fun BigInteger.plain() = toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        val hash = MessageDigest.getInstance("SHA-256").run {
            listOf(phone, tv).forEach { update(it.modulus.plain()); update(it.publicExponent.plain()) }
            digest(bytes.copyOfRange(1, 3))
        }
        return hash.takeIf { it[0] == bytes[0] }
    }

    /** Juste ce qu'il faut de protobuf. */
    internal class Proto {
        private val out = ByteArrayOutputStream()

        private fun varint(value: Long) {
            var rest = value
            while (rest and 0x7FL.inv() != 0L) { out.write((rest.toInt() and 0x7F) or 0x80); rest = rest ushr 7 }
            out.write(rest.toInt())
        }

        fun number(field: Int, value: Long) = apply { varint(field.toLong() shl 3); varint(value) }
        fun bytes(field: Int, value: ByteArray) = apply { varint((field.toLong() shl 3) or 2); varint(value.size.toLong()); out.write(value) }
        fun text(field: Int, value: String) = bytes(field, value.toByteArray())
        fun message(field: Int, value: Proto) = bytes(field, value.toByteArray())
        fun toByteArray(): ByteArray = out.toByteArray()

        fun send(socket: Socket) {
            val body = toByteArray()
            socket.getOutputStream().run { write(Proto().apply { varint(body.size.toLong()) }.toByteArray() + body); flush() }
        }

        class Read(private val numbers: Map<Int, Long>, private val parts: Map<Int, ByteArray>) {
            fun number(field: Int): Long? = numbers[field]
            fun bytes(field: Int): ByteArray? = parts[field]
        }

        companion object {
            private const val LIMIT = 1 shl 20

            private fun varint(from: InputStream): Long? {
                var value = 0L
                var shift = 0
                while (shift < 64) {
                    val byte = from.read()
                    if (byte < 0) return null
                    value = value or ((byte and 0x7F).toLong() shl shift)
                    if (byte and 0x80 == 0) return value
                    shift += 7
                }
                throw IOException("illisible")
            }

            private fun exactly(from: InputStream, size: Long): ByteArray {
                if (size !in 0..LIMIT) throw IOException("trop long")
                val bytes = ByteArray(size.toInt())
                var at = 0
                while (at < bytes.size) from.read(bytes, at, bytes.size - at).let { if (it < 0) throw IOException("coupé") else at += it }
                return bytes
            }

            /** Le message suivant ; null : la connexion est finie. */
            fun read(from: InputStream): Read? = varint(from)?.let { parse(exactly(from, it)) }

            fun parse(bytes: ByteArray): Read {
                val from = bytes.inputStream()
                val numbers = HashMap<Int, Long>()
                val parts = HashMap<Int, ByteArray>()
                while (true) {
                    val tag = varint(from) ?: break
                    val field = (tag ushr 3).toInt()
                    when ((tag and 7).toInt()) {
                        0 -> numbers[field] = varint(from) ?: break
                        1 -> exactly(from, 8)
                        2 -> parts[field] = exactly(from, varint(from) ?: break)
                        5 -> exactly(from, 4)
                        else -> throw IOException("illisible")
                    }
                }
                return Read(numbers, parts)
            }
        }
    }
}
