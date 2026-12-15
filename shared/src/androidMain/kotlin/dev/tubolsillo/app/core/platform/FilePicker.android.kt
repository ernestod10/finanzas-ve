package dev.tubolsillo.app.core.platform

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
actual fun rememberCsvImportPicker(onResult: FileResult): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            onResult(null, null)
        } else {
            onResult(readContent(context, uri), uri.lastPathSegment)
        }
    }
    return { launcher.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values")) }
}

@Composable
actual fun rememberJsonImportPicker(onResult: FileResult): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            onResult(null, null)
        } else {
            onResult(readContent(context, uri), uri.lastPathSegment)
        }
    }
    return { launcher.launch(arrayOf("application/json", "text/*", "*/*")) }
}

@Composable
actual fun rememberJsonExportPicker(
    defaultName: String,
    onResult: (ExportResult) -> Unit,
): (String) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val json = exportPendingJson
        exportPendingJson = null
        if (json == null || uri == null) {
            onResult(ExportResult.Cancelled)
            return@rememberLauncherForActivityResult
        }
        val error = runCatching {
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("No se pudo abrir el archivo.")
            stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.exceptionOrNull()
        onResult(
            if (error == null) ExportResult.Success
            else ExportResult.Error(error.message ?: "No se pudo guardar el archivo."),
        )
    }
    return { json: String ->
        exportPendingJson = json
        launcher.launch(defaultName)
    }
}

/** JSON pendiente entre el botón y la elección del destino en el picker. */
private var exportPendingJson: String? = null

/** CSV pendiente entre el botón y la elección del destino en el picker. */
private var exportPendingCsv: String? = null

@Composable
actual fun rememberCsvExportPicker(
    defaultName: String,
    onResult: (ExportResult) -> Unit,
): (String) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        val csv = exportPendingCsv
        exportPendingCsv = null
        if (csv == null || uri == null) {
            onResult(ExportResult.Cancelled)
            return@rememberLauncherForActivityResult
        }
        val error = runCatching {
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("No se pudo abrir el archivo.")
            stream.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
        }.exceptionOrNull()
        onResult(
            if (error == null) {
                ExportResult.Success
            } else {
                ExportResult.Error(error.message ?: "No se pudo guardar el archivo.")
            },
        )
    }
    return { csv: String ->
        exportPendingCsv = csv
        launcher.launch(defaultName)
    }
}

private fun readContent(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    }.getOrNull()

@Composable
actual fun rememberModelImportPicker(onResult: (path: String?, name: String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            onResult(null, null)
            return@rememberLauncherForActivityResult
        }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "modelo.task"
        val target = java.io.File(java.io.File(context.filesDir, "models").apply { mkdirs() }, name)
        // Copiar cientos de MB en el callback bloqueba el hilo principal: la app
        // se congelaba y el sistema la mataba (ANR). Se copia fuera del UI thread.
        android.widget.Toast.makeText(appContext, "Copiando modelo…", android.widget.Toast.LENGTH_SHORT).show()
        scope.launch {
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target.takeIf { it.length() > 0 }
                }.getOrNull()
            }
            onResult(copied?.absolutePath, name)
        }
    }
    return { launcher.launch(arrayOf("*/*")) }
}
