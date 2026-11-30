package com.alpha.repairaudit.security.integrity

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import java.security.InvalidKeyException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.NoSuchAlgorithmException
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.security.spec.InvalidKeySpecException

class KeystoreSigner : Signer {
    override suspend fun sign(message: ByteArray): SignResult {
        val keyStore = loadKeyStore() ?: return SignResult.Unavailable("Android Keystore is unavailable")
        val privateKey = try {
            (keyStore.getKey(KEY_ALIAS, null) as? java.security.PrivateKey) ?: createKeyPair()
                .private
        } catch (_: KeyStoreException) {
            return SignResult.Unavailable("Android Keystore could not access the signing key")
        } catch (_: UnrecoverableKeyException) {
            return SignResult.Unavailable("Android Keystore signing key is unavailable")
        } catch (_: NoSuchAlgorithmException) {
            return SignResult.Unavailable("Android Keystore signing algorithm is unavailable")
        } catch (_: InvalidKeyException) {
            return SignResult.Unavailable("Android Keystore signing key is unusable")
        }
        return try {
            val signer = Signature.getInstance(ALGORITHM)
            signer.initSign(privateKey)
            signer.update(message)
            SignResult.Signed(
                Base64.getEncoder().encodeToString(signer.sign()),
                KEY_ALIAS,
                ALGORITHM,
                isHardwareBacked(privateKey)
            )
        } catch (_: UserNotAuthenticatedException) {
            SignResult.Unavailable("Android Keystore signing key requires authentication")
        } catch (_: InvalidKeyException) {
            SignResult.Unavailable("Android Keystore signing key is unusable")
        } catch (_: NoSuchAlgorithmException) {
            SignResult.Unavailable("ECDSA signing is unavailable")
        }
    }

    override suspend fun verify(message: ByteArray, signatureBase64: String, keyAlias: String): SignatureCheck {
        val keyStore = loadKeyStore() ?: return SignatureCheck.UNAVAILABLE
        val publicKey = try {
            keyStore.getCertificate(keyAlias)?.publicKey ?: return SignatureCheck.KEY_MISSING
        } catch (_: KeyStoreException) {
            return SignatureCheck.UNAVAILABLE
        }
        return try {
            val verifier = Signature.getInstance(ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(message)
            if (verifier.verify(Base64.getDecoder().decode(signatureBase64))) SignatureCheck.VALID
            else SignatureCheck.INVALID
        } catch (_: IllegalArgumentException) {
            SignatureCheck.INVALID
        } catch (_: InvalidKeyException) {
            SignatureCheck.UNAVAILABLE
        } catch (_: NoSuchAlgorithmException) {
            SignatureCheck.UNAVAILABLE
        }
    }

    private fun loadKeyStore(): KeyStore? = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    } catch (_: KeyStoreException) {
        null
    } catch (_: NoSuchAlgorithmException) {
        null
    } catch (_: java.security.cert.CertificateException) {
        null
    } catch (_: java.io.IOException) {
        null
    }

    private fun createKeyPair(): java.security.KeyPair {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        generator.initialize(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build())
        return generator.generateKeyPair()
    }

    private fun isHardwareBacked(privateKey: java.security.PrivateKey): Boolean? = try {
        val factory = java.security.KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
        val keyInfo = factory.getKeySpec(privateKey, KeyInfo::class.java)
        keyInfo.isInsideSecureHardware
    } catch (_: InvalidKeySpecException) {
        null
    } catch (_: NoSuchAlgorithmException) {
        null
    }

    companion object {
        const val KEY_ALIAS = "repair_audit_integrity_v1"
        const val ALGORITHM = "SHA256withECDSA"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
