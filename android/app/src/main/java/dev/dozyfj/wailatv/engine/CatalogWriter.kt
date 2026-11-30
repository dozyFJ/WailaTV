package dev.dozyfj.wailatv.engine

import app.revanced.patcher.patch.Option
import app.revanced.patcher.patch.Patch
import app.revanced.patcher.patch.loadPatches
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.reflect.KClass
import kotlin.reflect.KType

/**
 * Читает набор патчей (.rvp) и сохраняет его описание в JSON.
 * Интерфейс работает только с этим JSON и никогда не загружает dex-классы патчей у себя —
 * так экран библиотеки и проверка совместимости почти не занимают памяти.
 */
object CatalogWriter {
    fun scan(bundle: File, output: File): Int {
        var failure: Throwable? = null
        val loaded = loadPatches(bundle, onFailedToLoad = { _, throwable -> failure = throwable })
        failure?.let { throw IllegalStateException("Не удалось загрузить патчи: ${it.message}", it) }
        val patches = loaded.patchesByFile.values.flatten().sortedBy { it.name.orEmpty().lowercase() }
        val array = JSONArray()
        patches.forEach { array.put(describe(it)) }
        val root = JSONObject()
            .put("format", 1)
            .put("scanned", System.currentTimeMillis())
            .put("patches", array)
        val tmp = File(output.path + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(output)) error("Не удалось сохранить описание набора")
        return patches.size
    }

    private fun describe(patch: Patch): JSONObject {
        val json = JSONObject()
            .put("name", patch.name)
            .put("description", patch.description ?: "")
            .put("use", patch.use)
        patch.compatiblePackages?.let { packages ->
            val list = JSONArray()
            packages.forEach { (name, versions) ->
                val entry = JSONObject().put("package", name)
                if (versions != null) entry.put("versions", JSONArray(versions.toList()))
                list.put(entry)
            }
            json.put("compatible", list)
        }
        if (patch.options.isNotEmpty()) {
            val options = JSONArray()
            patch.options.values.forEach { options.put(describe(it)) }
            json.put("options", options)
        }
        return json
    }

    private fun describe(option: Option<*>): JSONObject {
        val json = JSONObject()
            .put("key", option.name)
            .put("description", option.description ?: "")
            .put("required", option.required)
            .put("type", typeName(option.type))
            .put("default", toJson(option.default))
        option.values?.let { values ->
            val presets = JSONArray()
            values.forEach { (label, value) -> presets.put(JSONObject().put("label", label).put("value", toJson(value))) }
            json.put("values", presets)
        }
        return json
    }

    fun typeName(type: KType): String {
        val base = ((type.classifier as? KClass<*>)?.qualifiedName ?: type.toString())
            .removePrefix("kotlin.collections.").removePrefix("kotlin.")
        val arguments = type.arguments.mapNotNull { it.type?.let(::typeName) }
        return if (arguments.isEmpty()) base else "$base<${arguments.joinToString(",")}>"
    }

    fun toJson(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Boolean, is Number, is String -> value
        is Iterable<*> -> JSONArray().also { array -> value.forEach { array.put(toJson(it)) } }
        is Array<*> -> JSONArray().also { array -> value.forEach { array.put(toJson(it)) } }
        else -> value.toString()
    }
}
