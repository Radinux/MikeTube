package android.security.keystore

/** Le coffre de clés d'Android n'existe pas sur Linux : ces noms servent à compiler (le jumeau de GitHubSync s'en passe). */
object KeyProperties {
    const val KEY_ALGORITHM_AES = "AES"
    const val PURPOSE_ENCRYPT = 1
    const val PURPOSE_DECRYPT = 2
    const val BLOCK_MODE_GCM = "GCM"
    const val ENCRYPTION_PADDING_NONE = "NoPadding"
}

class KeyGenParameterSpec private constructor() : java.security.spec.AlgorithmParameterSpec {
    class Builder(alias: String, purposes: Int) {
        fun setBlockModes(vararg modes: String) = this
        fun setEncryptionPaddings(vararg paddings: String) = this
        fun setKeySize(size: Int) = this
        fun setUserAuthenticationRequired(on: Boolean) = this
        fun setRandomizedEncryptionRequired(on: Boolean) = this
        fun build() = KeyGenParameterSpec()
    }
}
