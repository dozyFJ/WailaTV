import app.revanced.patcher.patch.Patch
import app.revanced.patcher.patch.loadPatches
import app.revanced.patcher.patcher
import dev.dozyfj.wailatv.engine.ApkSigner
import dev.dozyfj.wailatv.engine.ApkWriter.applyTo
import dev.dozyfj.wailatv.engine.CatalogWriter
import org.json.JSONObject
import java.io.File
import kotlin.system.exitProcess

/**
 * Прогон движка WailaTV: читает набор патчей так же, как процесс патчера в приложении,
 * пишет каталог, патчит APK универсальным патчем (ресурсы + манифест через Apktool/aapt2),
 * записывает результат и подписывает его.
 * Аргументы: <patches.rvp> <input.apk> <рабочая папка> <aapt2>
 */
fun main(args: Array<String>) {
    val (rvpPath, apkPath, workPath, aaptPath) = args
    val rvp = File(rvpPath)
    val apk = File(apkPath)
    val work = File(workPath).apply { deleteRecursively(); mkdirs() }

    // 1. Каталог — как CatalogWriter в процессе :patcher.
    val catalog = File(work, "catalog.json")
    val count = CatalogWriter.scan(rvp, catalog)
    val patches = JSONObject(catalog.readText()).getJSONArray("patches")
    var youtube = 0
    for (i in 0 until patches.length()) {
        val compatible = patches.getJSONObject(i).optJSONArray("compatible") ?: continue
        for (c in 0 until compatible.length()) {
            if (compatible.getJSONObject(c).getString("package") == "com.google.android.youtube") youtube++
        }
    }
    println("✓ Каталог: патчей $count, для YouTube $youtube")
    check(count > 0) { "Набор пуст" }

    // 2. Выбор патча.
    var failure: Throwable? = null
    val loaded = loadPatches(rvp, onFailedToLoad = { _, t -> failure = t })
    failure?.let { throw it }
    val all = loaded.patchesByFile.values.flatten()
    val chosen: Patch = all.firstOrNull { it.name.equals("Change package name", ignoreCase = true) }
        ?: error("Нет универсального патча «Change package name»; есть: ${all.mapNotNull { it.name }.take(20)}")
    chosen.options["packageName"]?.let {
        @Suppress("UNCHECKED_CAST")
        (it as app.revanced.patcher.patch.Option<Any?>).value = "dev.dozyfj.wailatv.smoketest"
    }
    println("✓ Патч: ${chosen.name}")

    // 3. Патчинг.
    val started = System.currentTimeMillis()
    val run = patcher(
        apkFile = apk,
        temporaryFilesPath = File(work, "tmp"),
        aaptBinaryPath = File(aaptPath),
        frameworkFileDirectory = File(work, "framework").apply { mkdirs() }.absolutePath,
    ) { packageName, versionName ->
        println("  Манифест: $packageName $versionName")
        setOf(chosen)
    }
    val result = run { patchResult ->
        patchResult.exception?.let { throw IllegalStateException("Патч ${patchResult.patch.name} упал", it) }
        println("  ✓ ${patchResult.patch.name}")
    }

    // 4. Запись и подпись — как в PatchJob.
    val unsigned = File(work, "unsigned.apk")
    apk.copyTo(unsigned, overwrite = true)
    result.applyTo(unsigned)
    val keystore = File(work, "test.keystore")
    ApkSigner.createKeyStore(keystore, "WailaTV", "WailaTV")
    val pair = ApkSigner.readKeyPair(keystore, "WailaTV", "WailaTV")
    val signed = File(work, "patched.apk")
    ApkSigner.sign(unsigned, signed, "WailaTV", pair)
    println("✓ APK: ${signed.length() / 1024} КБ за ${(System.currentTimeMillis() - started) / 1000} с, подпись ${ApkSigner.fingerprint(pair.certificate).take(23)}…")
    if (!signed.isFile) exitProcess(1)
}
