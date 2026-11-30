/*
 * Основано на app.revanced.library.ApkUtils.applyTo из ReVanced Library
 * (https://github.com/ReVanced/revanced-library, GPL-3.0-or-later).
 */
package dev.dozyfj.wailatv.engine

import app.revanced.patcher.PatchesResult
import com.android.tools.build.apkzlib.zip.AlignmentRules
import com.android.tools.build.apkzlib.zip.StoredEntry
import com.android.tools.build.apkzlib.zip.ZFile
import com.android.tools.build.apkzlib.zip.ZFileOptions
import java.io.File

object ApkWriter {
    private const val RES_PREFIX = "res/"

    private val zFileOptions = ZFileOptions().setAlignmentRule(
        AlignmentRules.compose(
            // Нативные библиотеки выравниваются по странице, чтобы их можно было грузить без распаковки.
            AlignmentRules.constantForSuffix(".so", 4096),
            AlignmentRules.constant(4),
        ),
    )

    /**
     * Записывает результат патчинга в [apkFile] (копию исходного APK):
     * новые dex, ресурсы из AAPT, «сырые» ресурсы и удаление помеченных файлов, затем выравнивание.
     */
    fun PatchesResult.applyTo(apkFile: File) {
        ZFile.openReadWrite(apkFile, zFileOptions).use { target ->
            dexFiles.forEach { dex ->
                dex.stream.use { target.add(dex.name, it) }
            }
            resources?.let { resources ->
                resources.resourcesApk?.let { resourcesApk ->
                    ZFile.openReadOnly(resourcesApk).use { compiled ->
                        target.entries().filter { it.centralDirectoryHeader.name.startsWith(RES_PREFIX) }
                            .forEach(StoredEntry::delete)
                        target.mergeFrom(compiled) { false }
                    }
                }
                resources.otherResources?.let { other ->
                    target.addAllRecursively(other) { file ->
                        file.relativeTo(other).invariantSeparatorsPath !in resources.doNotCompress
                    }
                }
                if (resources.deleteResources.isNotEmpty()) {
                    target.entries().filter { it.centralDirectoryHeader.name in resources.deleteResources }
                        .forEach(StoredEntry::delete)
                }
            }
            target.realign()
        }
    }
}
