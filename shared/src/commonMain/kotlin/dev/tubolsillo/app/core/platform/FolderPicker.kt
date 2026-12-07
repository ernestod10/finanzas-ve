package dev.tubolsillo.app.core.platform

import androidx.compose.runtime.Composable

/**
 * Selector de carpeta con permiso persistente. Devuelve el URI del árbol o
 * null si el usuario canceló. Android: ACTION_OPEN_DOCUMENT_TREE.
 */
@Composable
expect fun rememberFolderPicker(onResult: (uri: String?) -> Unit): () -> Unit
