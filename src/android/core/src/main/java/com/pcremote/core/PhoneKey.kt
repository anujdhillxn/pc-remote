package com.pcremote.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.jcraft.jsch.Identity
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

internal object PhoneKey {
    private const val ALIAS = "pc-remote-ssh"
    val identity by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .build())
                generateKeyPair()
            }
        }
        RsaIdentity(store.getCertificate(ALIAS).publicKey as RSAPublicKey, store.getKey(ALIAS, null) as PrivateKey)
    }
}

/** JSch asks for a signature, never the bytes of the Android Keystore private key. */
internal class RsaIdentity(publicKey: RSAPublicKey, private val signingKey: PrivateKey) : Identity {
    private val blob = fields("ssh-rsa".toByteArray(), publicKey.publicExponent.toByteArray(), publicKey.modulus.toByteArray())
    val encoded: String get() = Base64.getEncoder().encodeToString(blob)

    override fun getName() = "pc-remote-android"
    override fun getAlgName() = "ssh-rsa"
    override fun getPublicKeyBlob() = blob.copyOf()
    override fun isEncrypted() = false
    override fun setPassphrase(passphrase: ByteArray?) = true
    override fun clear() = Unit
    override fun getSignature(data: ByteArray) = getSignature(data, "rsa-sha2-256")
    override fun getSignature(data: ByteArray, alg: String): ByteArray {
        val signature = Signature.getInstance(when (alg) {
            "rsa-sha2-256" -> "SHA256withRSA"
            "rsa-sha2-512" -> "SHA512withRSA"
            else -> error("Unsupported signature: $alg")
        })
        signature.initSign(signingKey)
        signature.update(data)
        return fields(alg.toByteArray(), signature.sign())
    }

    private fun fields(vararg values: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            for (value in values) {
                out.writeInt(value.size)
                out.write(value)
            }
        }
        return bytes.toByteArray()
    }
}
