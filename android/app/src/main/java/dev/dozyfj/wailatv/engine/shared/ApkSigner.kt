/*
 * Основано на app.revanced.library.ApkSigner из ReVanced Library
 * (https://github.com/ReVanced/revanced-library, GPL-3.0-or-later).
 * Изменения WailaTV: упрощённый API, отпечаток сертификата для экрана «Подпись».
 */
package dev.dozyfj.wailatv.engine

import com.android.apksig.ApkSigner.SignerConfig
import com.android.apksig.KeyConfig
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Locale

object ApkSigner {
    /** Срок действия нового сертификата: ~30 лет, чтобы обновления ставились поверх. */
    private const val VALIDITY_MS = 30L * 365 * 24 * 60 * 60 * 1000

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    class KeyPair(val privateKey: PrivateKey, val certificate: X509Certificate)

    private fun newKeyStoreInstance(): KeyStore = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME)

    @JvmStatic
    fun newKeyPair(commonName: String): KeyPair {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair()
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val name = X500Name("CN=$commonName")
        val holder = X509v3CertificateBuilder(
            name,
            BigInteger.valueOf(SecureRandom().nextLong()).abs(),
            Date(System.currentTimeMillis()),
            Date(System.currentTimeMillis() + VALIDITY_MS),
            Locale.ENGLISH,
            name,
            SubjectPublicKeyInfo.getInstance(keyPair.public.encoded),
        ).build(contentSigner)
        return KeyPair(keyPair.private, JcaX509CertificateConverter().getCertificate(holder))
    }

    /** Создаёт новое хранилище ключей с одной записью и записывает его в [file]. */
    @JvmStatic
    fun createKeyStore(file: File, alias: String, password: String) {
        val pair = newKeyPair(alias)
        val keyStore = newKeyStoreInstance().apply {
            load(null)
            setKeyEntry(alias, pair.privateKey, password.toCharArray(), arrayOf(pair.certificate))
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { keyStore.store(it, null) }
        if (!tmp.renameTo(file)) throw IOException("Не удалось сохранить хранилище ключей")
    }

    /**
     * Читает хранилище ключей. Поддерживаются BKS (так экспортирует ReVanced Manager) и PKCS12.
     */
    @JvmStatic
    fun readKeyStore(input: InputStream, storePassword: String?): KeyStore {
        val bytes = input.readBytes()
        var failure: Exception? = null
        for (type in listOf("BKS", "PKCS12")) {
            try {
                val keyStore = if (type == "BKS") newKeyStoreInstance() else KeyStore.getInstance(type)
                keyStore.load(bytes.inputStream(), storePassword?.toCharArray())
                return keyStore
            } catch (e: Exception) {
                if (e.cause is UnrecoverableKeyException) throw IllegalArgumentException("Неверный пароль хранилища")
                failure = e
            }
        }
        throw IllegalArgumentException("Файл не похож на хранилище ключей BKS или PKCS12", failure)
    }

    /** Первый псевдоним с закрытым ключом — для подсказки при импорте. */
    @JvmStatic
    fun firstKeyAlias(keyStore: KeyStore): String? =
        keyStore.aliases().toList().firstOrNull { keyStore.isKeyEntry(it) }

    @JvmStatic
    fun readKeyPair(keyStore: KeyStore, alias: String, password: String): KeyPair {
        require(keyStore.containsAlias(alias)) { "В хранилище нет ключа «$alias»" }
        val key = try {
            keyStore.getKey(alias, password.toCharArray()) as PrivateKey
        } catch (_: UnrecoverableKeyException) {
            throw IllegalArgumentException("Неверный пароль ключа «$alias»")
        }
        return KeyPair(key, keyStore.getCertificate(alias) as X509Certificate)
    }

    @JvmStatic
    fun readKeyPair(file: File, alias: String, password: String): KeyPair =
        file.inputStream().use { readKeyPair(readKeyStore(it, null), alias, password) }

    /** SHA-256 отпечаток сертификата в виде AA:BB:… */
    @JvmStatic
    fun fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString(":") { "%02X".format(it) }

    /** Подписывает APK схемами v1+v2+v3 (по умолчанию apksig). */
    @JvmStatic
    fun sign(input: File, output: File, signerName: String, pair: KeyPair) {
        com.android.apksig.ApkSigner.Builder(
            listOf(
                SignerConfig.Builder(signerName, KeyConfig.Jca(pair.privateKey), listOf(pair.certificate)).build(),
            ),
        ).setInputApk(input).setOutputApk(output).setMinSdkVersion(21).build().sign()
    }
}
