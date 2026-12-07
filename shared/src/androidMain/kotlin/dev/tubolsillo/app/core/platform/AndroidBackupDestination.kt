package dev.tubolsillo.app.core.platform

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.tubolsillo.app.domain.repo.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Escribe en el árbol SAF elegido con DocumentFile y permiso persistente. */
class AndroidBackupDestination(
    private val context: Context,
    private val settings: SettingsRepository,
) : BackupDestination {

    override suspend fun write(name: String, content: String) = withContext(Dispatchers.IO) {
        val dir = tree() ?: throw BackupPermissionLostException()
        try {
            val file = dir.findFile(name)
                ?: dir.createFile(MIME_TYPE, name)
                ?: throw BackupPermissionLostException()
            val stream = context.contentResolver.openOutputStream(file.uri, "wt")
                ?: throw BackupPermissionLostException()
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        } catch (e: BackupPermissionLostException) {
            throw e
        } catch (_: SecurityException) {
            throw BackupPermissionLostException()
        }
    }

    override suspend fun list(): List<String> = withContext(Dispatchers.IO) {
        val dir = tree() ?: throw BackupPermissionLostException()
        try {
            dir.listFiles().mapNotNull { file -> if (file.isFile) file.name else null }
        } catch (_: SecurityException) {
            throw BackupPermissionLostException()
        }
    }

    override suspend fun delete(name: String): Unit = withContext(Dispatchers.IO) {
        val dir = tree() ?: throw BackupPermissionLostException()
        try {
            dir.findFile(name)?.delete()
            Unit
        } catch (_: SecurityException) {
            throw BackupPermissionLostException()
        }
    }

    private suspend fun tree(): DocumentFile? {
        val raw = settings.autoBackupTreeUriNow() ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val dir = runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull() ?: return null
        return dir.takeIf { it.exists() && it.isDirectory && it.canWrite() }
    }

    private companion object {
        const val MIME_TYPE = "application/octet-stream"
    }
}
