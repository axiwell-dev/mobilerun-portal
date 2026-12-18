package com.mobilerun.portal.localagent

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import java.io.File

/**
 * Import et inventaire des fichiers modèle GGUF (+ mmproj vision) dans le
 * stockage privé de l'app. Aucun téléchargement : l'utilisatrice fournit les
 * fichiers (sélecteur de fichiers Android), rien ne transite par le réseau.
 */
class LocalModelManager(private val context: Context) {

    data class ModelFiles(
        val model: File?,
        val mmproj: File?,
    ) {
        val ready: Boolean get() = model != null
        val totalBytes: Long get() = (model?.length() ?: 0L) + (mmproj?.length() ?: 0L)
    }

    private val dir: File
        get() = File(context.filesDir, "local-models").apply { mkdirs() }

    fun current(): ModelFiles {
        val files = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        val mmproj = files.firstOrNull { it.name.contains("mmproj", ignoreCase = true) }
        val model = files.firstOrNull {
            it.name.endsWith(".gguf", ignoreCase = true) && it != mmproj
        }
        return ModelFiles(model, mmproj)
    }

    /**
     * Copie un fichier choisi par l'utilisatrice dans le stockage privé.
     * @return le fichier importé, ou lève IllegalStateException si l'espace
     *         disque libre est insuffisant (marge 500 Mo).
     */
    fun importFile(uri: Uri, displayName: String): File {
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        require(safeName.endsWith(".gguf", ignoreCase = true)) {
            "Seuls les fichiers .gguf sont acceptés (modèle ou mmproj)."
        }
        val dest = File(dir, safeName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output ->
                val buffer = ByteArray(1 shl 20)
                var copied = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    copied += read
                    if (copied % (256L shl 20) == 0L && freeBytes() < 500_000_000L) {
                        dest.delete()
                        throw IllegalStateException("Espace disque insuffisant pour le modèle.")
                    }
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IllegalStateException("Impossible d'ouvrir le fichier choisi.")
        return dest
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun freeBytes(): Long = StatFs(dir.absolutePath).availableBytes

    fun totalRamBytes(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem
    }

    /** Résumé lisible pour l'UI, avec la recommandation RAM. */
    fun statusSummary(): String {
        val files = current()
        val ram = totalRamBytes()
        val rec = ModelAdvisor.recommend(ram)
        val sb = StringBuilder()
        sb.append("RAM totale : ").append(formatBytes(ram)).append('\n')
        sb.append(ModelAdvisor.describe(rec)).append('\n')
        if (files.model == null) {
            sb.append("Aucun modèle importé.")
        } else {
            sb.append("Modèle : ").append(files.model.name)
                .append(" (").append(formatBytes(files.model.length())).append(")\n")
            sb.append(
                if (files.mmproj != null) {
                    "Vision (mmproj) : ${files.mmproj.name} (${formatBytes(files.mmproj.length())})"
                } else {
                    "Vision (mmproj) : absent — texte seul, pas de capture d'écran."
                }
            )
            if (!ModelAdvisor.fitsInRam(files.model.length(), files.mmproj?.length() ?: 0L, ram)) {
                sb.append("\n⚠️ Ce modèle semble trop gros pour la RAM : risque de fermeture par Android.")
            }
        }
        return sb.toString()
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.1f Go".format(bytes / 1e9)
        bytes >= 1_000_000L -> "%.0f Mo".format(bytes / 1e6)
        else -> "$bytes o"
    }
}
