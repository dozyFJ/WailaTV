package dev.dozyfj.wailatv.engine

import android.content.Context
import android.os.Build
import app.revanced.patcher.patch.Option
import app.revanced.patcher.patch.Patch
import app.revanced.patcher.patch.loadPatches
import app.revanced.patcher.patcher
import dev.dozyfj.wailatv.Protocol
import dev.dozyfj.wailatv.engine.ApkWriter.applyTo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.reflect.KClass

/**
 * Одна задача патчинга. Всё, что относится к задаче, лежит в её папке:
 * job.json (параметры от интерфейса), log.txt, result.json и готовый patched.apk.
 * Так история и журнал ошибок переживают закрытие приложения и не требуют общей базы.
 */
class PatchJob(
    private val context: Context,
    private val dir: File,
    private val events: Events,
) {
    interface Events {
        fun step(step: Int, detail: String, percent: Int)
        fun log(level: String, line: String)
    }

    private val job = JSONObject(File(dir, "job.json").readText())
    private val log = File(dir, "log.txt").printWriter()
    private val started = System.currentTimeMillis()

    private fun log(level: String, line: String) {
        synchronized(log) {
            log.println("$level ${line.replace("\n", "\n  ")}")
            log.flush()
        }
        events.log(level, line)
    }

    private fun step(step: Int, detail: String, percent: Int) {
        log(Protocol.LEVEL_INFO, "▸ ${Protocol.STEPS[step]}${if (detail.isEmpty()) "" else ": $detail"}")
        events.step(step, detail, percent)
    }

    /** Перехватывает java.util.logging от патчера и Apktool. */
    private val javaLogging = object : Handler() {
        override fun publish(record: LogRecord) {
            val message = record.message ?: return
            val level = when {
                record.level.intValue() >= Level.SEVERE.intValue() -> Protocol.LEVEL_ERROR
                record.level.intValue() >= Level.WARNING.intValue() -> Protocol.LEVEL_WARN
                else -> Protocol.LEVEL_INFO
            }
            log(level, message)
        }

        override fun flush() = Unit
        override fun close() = Unit
    }

    fun run(): Boolean {
        val result = JSONObject()
        val applied = JSONArray()
        val failed = JSONArray()
        val root = Logger.getLogger("")
        val previousLevel = root.level
        val previousHandlers = root.handlers.toList()
        previousHandlers.forEach(root::removeHandler)
        root.level = Level.INFO
        root.addHandler(javaLogging)
        val temp = File(context.cacheDir, "patcher/" + dir.name)
        val unsigned = File(temp, "unsigned.apk")
        var ok = false
        try {
            execute(temp, unsigned, applied, failed)
            ok = true
        } catch (t: Throwable) {
            val trace = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()
            log(Protocol.LEVEL_ERROR, trace)
            result.put("error", (t.message ?: t.javaClass.simpleName).take(2000))
            result.put("trace", trace.take(20000))
            File(dir, "patched.apk").delete()
        } finally {
            root.removeHandler(javaLogging)
            previousHandlers.forEach(root::addHandler)
            root.level = previousLevel
            if (!job.optBoolean("keepTemp")) temp.deleteRecursively()
            job.optString("input").takeIf { it.isNotEmpty() && job.optBoolean("deleteInput", true) }
                ?.let { File(it).delete() }
        }
        val output = File(dir, "patched.apk")
        result.put("ok", ok)
            .put("finished", System.currentTimeMillis())
            .put("durationMs", System.currentTimeMillis() - started)
            .put("applied", applied)
            .put("failed", failed)
        if (ok) result.put("output", output.name).put("size", output.length())
        val tmp = File(dir, "result.json.tmp")
        tmp.writeText(result.toString())
        tmp.renameTo(File(dir, "result.json"))
        if (ok) step(Protocol.STEP_DONE, "APK готов", 100)
        synchronized(log) { log.close() }
        return ok
    }

    private fun execute(temp: File, unsigned: File, applied: JSONArray, failed: JSONArray) {
        step(Protocol.STEP_PREPARE, "", 1)
        val source = File(job.getString("input"))
        require(source.isFile) { "Исходный APK не найден: ${source.path}" }
        val runtime = Runtime.getRuntime()
        log(Protocol.LEVEL_INFO, "WailaTV · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.joinToString()}")
        log(Protocol.LEVEL_INFO, "Память процесса патчера: ${runtime.maxMemory() / (1024 * 1024)} МБ")
        log(Protocol.LEVEL_INFO, "Приложение: ${job.optString("label")} ${job.optString("packageName")} ${job.optString("versionName")}")
        val aapt = File(context.applicationInfo.nativeLibraryDir, "libaapt2.so")
        require(aapt.isFile) { "aapt2 не найден для ABI ${Build.SUPPORTED_ABIS.joinToString()} — устройство не поддерживается" }
        val framework = File(context.filesDir, "framework").apply { mkdirs() }
        temp.deleteRecursively()
        temp.mkdirs()
        val input = if (dev.dozyfj.wailatv.split.SplitMerger.isBundle(source)) {
            step(Protocol.STEP_PREPARE, "склейка сплитов", 2)
            val merged = File(temp, "merged.apk")
            dev.dozyfj.wailatv.split.SplitMerger.merge(source, merged, temp, Build.SUPPORTED_ABIS) { log(Protocol.LEVEL_INFO, it) }
            merged
        } else {
            source
        }

        step(Protocol.STEP_LOAD, "", 4)
        val continueOnError = job.optBoolean("continueOnError")
        val selected = LinkedHashSet<Patch>()
        val bundles = job.getJSONArray("bundles")
        for (i in 0 until bundles.length()) {
            val spec = bundles.getJSONObject(i)
            val file = File(spec.getString("path"))
            var failure: Throwable? = null
            val loaded = loadPatches(file, onFailedToLoad = { _, t -> failure = t })
            failure?.let { throw IllegalStateException("Набор «${spec.optString("name")}» не загрузился: ${it.message}", it) }
            val byName = loaded.patchesByFile.values.flatten().associateBy { it.name }
            val names = spec.getJSONArray("patches")
            val options = spec.optJSONObject("options") ?: JSONObject()
            for (n in 0 until names.length()) {
                val name = names.getString(n)
                val patch = byName[name] ?: throw IllegalArgumentException("В наборе «${spec.optString("name")}» нет патча «$name»")
                options.optJSONObject(name)?.let { applyOptions(patch, it) }
                selected += patch
            }
            log(Protocol.LEVEL_INFO, "Набор ${spec.optString("name")} ${spec.optString("version")}: выбрано ${names.length()} из ${byName.size}")
        }
        require(selected.isNotEmpty()) { "Не выбрано ни одного патча" }

        step(Protocol.STEP_READ, input.name, 8)
        val patching = patcher(
            apkFile = input,
            temporaryFilesPath = File(temp, "work"),
            aaptBinaryPath = aapt,
            frameworkFileDirectory = framework.absolutePath,
        ) { packageName, versionName ->
            if (packageName != job.optString("packageName")) {
                log(Protocol.LEVEL_WARN, "Пакет в манифесте: $packageName (ожидался ${job.optString("packageName")})")
            }
            log(Protocol.LEVEL_INFO, "Манифест: $packageName $versionName")
            selected
        }

        step(Protocol.STEP_PATCH, "0 из ${selected.size}", 15)
        var done = 0
        val patched = patching { patchResult ->
            val patch = patchResult.patch
            val exception = patchResult.exception
            done++
            if (exception == null) {
                applied.put(patch.name)
                log(Protocol.LEVEL_INFO, "✓ ${patch.name}")
            } else {
                failed.put(JSONObject().put("name", patch.name).put("error", (exception.message ?: exception.toString()).take(4000)))
                log(Protocol.LEVEL_ERROR, "✗ ${patch.name}: ${exception.stackTraceToString()}")
                if (!continueOnError) throw IllegalStateException("Патч «${patch.name}» завершился с ошибкой", exception)
            }
            val percent = 15 + (done.coerceAtMost(selected.size) * 65 / selected.size)
            events.step(Protocol.STEP_PATCH, "$done из ${selected.size} · ${patch.name}", percent)
        }

        step(Protocol.STEP_WRITE, "", 82)
        input.copyTo(unsigned, overwrite = true)
        patched.applyTo(unsigned)

        step(Protocol.STEP_SIGN, job.optString("alias"), 92)
        val keystore = File(job.getString("keystore"))
        if (!keystore.isFile) ApkSigner.createKeyStore(keystore, job.getString("alias"), job.getString("password"))
        val pair = ApkSigner.readKeyPair(keystore, job.getString("alias"), job.getString("password"))
        val output = File(dir, "patched.apk")
        val signing = File(dir, "patched.apk.tmp")
        ApkSigner.sign(unsigned, signing, job.optString("signer", "WailaTV"), pair)
        if (!signing.renameTo(output)) error("Не удалось сохранить подписанный APK")
        unsigned.delete()
        log(Protocol.LEVEL_INFO, "Подписано ключом ${ApkSigner.fingerprint(pair.certificate)}")
        log(Protocol.LEVEL_INFO, "Готово за ${(System.currentTimeMillis() - started) / 1000} с, размер ${output.length() / 1024} КБ")
    }

    /** Значения из интерфейса приходят как JSON — приводим их к типу опции. */
    private fun applyOptions(patch: Patch, values: JSONObject) {
        val keys = values.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val option = patch.options[key] ?: throw IllegalArgumentException("У патча «${patch.name}» нет опции «$key»")
            val value = convert(option, values.opt(key))
            @Suppress("UNCHECKED_CAST")
            (option as Option<Any?>).value = value
            log(Protocol.LEVEL_INFO, "Опция ${patch.name} → $key = $value")
        }
    }

    private fun convert(option: Option<*>, raw: Any?): Any? {
        if (raw == null || raw == JSONObject.NULL) return null
        return convert((option.type.classifier as? KClass<*>), option.type.arguments.firstOrNull()?.type?.classifier as? KClass<*>, raw)
    }

    private fun convert(type: KClass<*>?, element: KClass<*>?, raw: Any): Any? = when (type) {
        String::class -> raw.toString()
        Boolean::class -> if (raw is Boolean) raw else raw.toString().toBooleanStrict()
        Int::class -> if (raw is Number) raw.toInt() else raw.toString().trim().toInt()
        Long::class -> if (raw is Number) raw.toLong() else raw.toString().trim().toLong()
        Float::class -> if (raw is Number) raw.toFloat() else raw.toString().trim().toFloat()
        Double::class -> if (raw is Number) raw.toDouble() else raw.toString().trim().toDouble()
        List::class, Collection::class, Iterable::class -> {
            val array = raw as? JSONArray ?: JSONArray().put(raw)
            (0 until array.length()).map { convert(element, null, array.get(it)) }
        }
        Set::class -> {
            val array = raw as? JSONArray ?: JSONArray().put(raw)
            (0 until array.length()).map { convert(element, null, array.get(it)) }.toSet()
        }
        else -> raw
    }
}
