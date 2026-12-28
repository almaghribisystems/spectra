package com.almaghribisystems.spectra.data.googletv

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * Android TV Remote v2 identity.
 *
 * The client RSA private key is generated and retained by Android Keystore;
 * it is never exported to app files or protected by a source-coded password.
 * The TV's self-signed certificate is authenticated through the protocol's
 * six-character pairing-code proof, not through public CA validation.
 */
object KeyManagerHelper {
    private const val KEY_ALIAS = "spectra_google_tv_remote"
    private const val PREFS_NAME = "spectra_google_tv_pairings"
    private const val KEY_PAIRED_PREFIX = "host_paired_"
    private const val KEY_CERT_PIN_PREFIX = "host_cert_sha256_"

    fun isHostPaired(context: Context, host: String): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PAIRED_PREFIX + host, false)

    fun setHostPaired(context: Context, host: String, paired: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PAIRED_PREFIX + host, paired).apply()
    }

    fun forgetHost(context: Context, host: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_PAIRED_PREFIX + host).remove(KEY_CERT_PIN_PREFIX + host).apply()
    }

    fun pinHostCertificate(context: Context, host: String, certificate: X509Certificate) {
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { b -> "%02X".format(b) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_CERT_PIN_PREFIX + host, fingerprint).apply()
    }

    fun verifyHostCertificate(context: Context, host: String, certificate: X509Certificate) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val expected = prefs.getString(KEY_CERT_PIN_PREFIX + host, null) ?: throw SecurityException("No trusted TV certificate is stored. Pair with the TV again.")
        val actual = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { b -> "%02X".format(b) }
        if (!MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())) throw SecurityException("The Google TV certificate changed. Re-pair only if you recognize this television.")
    }
    fun getOrCreateSslContext(context: Context, clientName: String = "SPECTRA"): SSLContext {
        val keyStore = getOrCreateKeyStore(clientName)
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).run {
            init(keyStore, null)
            keyManagers
        }
        val pairingTrust = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        return SSLContext.getInstance("TLSv1.2").apply {
            init(keyManagers, pairingTrust, SecureRandom())
        }
    }

    fun getClientCertificate(context: Context): X509Certificate =
        getOrCreateKeyStore("SPECTRA").getCertificate(KEY_ALIAS) as X509Certificate

    private fun getOrCreateKeyStore(clientName: String): KeyStore {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val now = System.currentTimeMillis()
            val subject = X500Principal("CN=$clientName (${Build.MODEL ?: "Android Phone"})")
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            generator.initialize(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
                )
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(subject)
                    .setCertificateSerialNumber(BigInteger.valueOf(now.coerceAtLeast(1L)))
                    .setCertificateNotBefore(Date(now - 86_400_000L))
                    .setCertificateNotAfter(Date(now + 10L * 365 * 86_400_000L))
                    .build()
            )
            generator.generateKeyPair()
        }
        return keyStore
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = if (hex.length % 2 != 0) "0$hex" else hex
        return ByteArray(clean.length / 2) { index ->
            clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    /**
     * SHA-256(client modulus || client exponent || server modulus ||
     * server exponent || PIN suffix), with the first PIN byte used as a check byte.
     */
    fun computePairingSecret(
        clientCert: X509Certificate,
        serverCert: X509Certificate,
        pinCode: String
    ): ByteArray {
        val cleanPin = pinCode.trim().uppercase()
        require(cleanPin.length == 6 && cleanPin.all { it in "0123456789ABCDEF" }) {
            "PIN code must be exactly six hexadecimal characters."
        }
        val clientPub = clientCert.publicKey as RSAPublicKey
        val serverPub = serverCert.publicKey as RSAPublicKey
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(hexToBytes(clientPub.modulus.toString(16).uppercase()))
        digest.update(hexToBytes("0" + clientPub.publicExponent.toString(16).uppercase()))
        digest.update(hexToBytes(serverPub.modulus.toString(16).uppercase()))
        digest.update(hexToBytes("0" + serverPub.publicExponent.toString(16).uppercase()))
        digest.update(hexToBytes(cleanPin.substring(2)))
        val result = digest.digest()
        val expected = cleanPin.substring(0, 2).toInt(16)
        val actual = result[0].toInt() and 0xFF
        require(expected == actual) { "TV pairing code verification failed." }
        return result
    }
}
