package dev.tubolsillo.app.ui.categories

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.ui.components.ACCOUNT_PALETTE
import dev.tubolsillo.app.ui.components.CategoryIcons
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.parseAccountColor
import org.koin.compose.viewmodel.koinViewModel

/** Gestión de categorías del presupuesto: agregar, renombrar, recolorear, borrar. */
@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    viewModel: CategoriesViewModel = koinViewModel(),
) {
    val categories by viewModel.categories.collectAsState()
    var editing by remember { mutableStateOf<CategoryEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CategoryEntity?>(null) }
    val snackbar = LocalSnackbar.current

    IOSScreen(
        title = "Categorías",
        onBack = onBack,
        actions = {
            dev.tubolsillo.app.ui.components.HeaderAction("Nueva") { creating = true }
        },
    ) {
        item(key = "intro", contentType = "intro") {
            dev.tubolsillo.app.ui.components.GroupFooter(
                "Las categorías definen tu presupuesto mensual. Toca cualquiera para editar su nombre o color."
            )
        }
        if (categories.isEmpty()) {
            item(key = "empty") {
                dev.tubolsillo.app.ui.components.GroupFooter("Aún no tienes categorías. Toca «Nueva» arriba para crear una.")
            }
        } else {
            item(key = "list", contentType = "group") {
                dev.tubolsillo.app.ui.components.GroupedGroup {
                    categories.forEachIndexed { index, category ->
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editing = category }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val iconVector = CategoryIcons.vector(category.iconKey)
                                val tint = parseAccountColor(category.colorHex)
                                    ?: MaterialTheme.colorScheme.primary
                                if (iconVector != null) {
                                    Icon(
                                        imageVector = iconVector,
                                        contentDescription = CategoryIcons.label(category.iconKey),
                                        tint = tint,
                                        modifier = Modifier.size(22.dp),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(18.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = tint,
                                            modifier = Modifier.size(14.dp),
                                        ) {}
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = category.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { pendingDelete = category },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Eliminar",
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (index != categories.lastIndex) {
                                androidx.compose.material3.HorizontalDivider(
                                    modifier = Modifier.padding(start = 46.dp, end = 16.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        CategoryDialog(
            title = "Nueva categoría",
            initialName = "",
            initialColor = ACCOUNT_PALETTE[0],
            initialIcon = null,
            onDismiss = { creating = false },
            onSave = { name, color, icon ->
                viewModel.add(name, color, icon)
                creating = false
            },
        )
    }
    editing?.let { category ->
        CategoryDialog(
            title = "Editar categoría",
            initialName = category.name,
            initialColor = category.colorHex ?: ACCOUNT_PALETTE[0],
            initialIcon = category.iconKey,
            onDismiss = { editing = null },
            onSave = { name, color, icon ->
                viewModel.update(category.id, name, color, icon)
                editing = null
            },
        )
    }
    pendingDelete?.let { category ->
        ConfirmDeleteDialog(
            title = "¿Eliminar «" + category.name + "»?",
            message = "Los movimientos y límites dejarán de mostrarla.",
            onConfirm = {
                viewModel.delete(category)
                snackbar?.show(message = "Categoría eliminada", actionLabel = "Deshacer") {
                    viewModel.undoDelete(category.id)
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun CategoryDialog(
    title: String,
    initialName: String,
    initialColor: String,
    initialIcon: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, colorHex: String?, iconKey: String?) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var colorHex by remember { mutableStateOf(initialColor) }
    var iconKey by remember { mutableStateOf(initialIcon) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre (ej. Comida)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ACCOUNT_PALETTE.forEach { hex ->
                        val selected = colorHex == hex
                        Surface(
                            shape = CircleShape,
                            color = parseAccountColor(hex) ?: MaterialTheme.colorScheme.primary,
                            border = if (selected) {
                                BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                            } else {
                                null
                            },
                            modifier = Modifier
                                .size(if (selected) 30.dp else 26.dp)
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { colorHex = hex },
                                )
                                .semantics { contentDescription = colorNameFor(hex) },
                        ) {}
                    }
                }
                Text(
                    text = "Icono",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // "Sin icono" primero: la categoría vuelve al punto de color.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconChoice(
                        icon = null,
                        label = "Sin icono",
                        selected = iconKey == null,
                        tint = parseAccountColor(colorHex) ?: MaterialTheme.colorScheme.primary,
                        onClick = { iconKey = null },
                    )
                    CategoryIcons.options.forEach { option ->
                        IconChoice(
                            icon = option.vector,
                            label = option.label,
                            selected = iconKey == option.key,
                            tint = parseAccountColor(colorHex) ?: MaterialTheme.colorScheme.primary,
                            onClick = { iconKey = option.key },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(name.trim(), colorHex, iconKey) },
            ) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        },
    )
}

/** Un icono del selector: cuadrado con borde cuando está elegido. */
@Composable
private fun IconChoice(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    label: String,
    selected: Boolean,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = dev.tubolsillo.app.ui.theme.TubolsilloShapes.tile,
        color = if (selected) tint.copy(alpha = 0.18f) else Color.Transparent,
        border = if (selected) BorderStroke(1.5.dp, tint) else null,
        modifier = Modifier.size(40.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
            } else {
                Surface(shape = CircleShape, color = tint.copy(alpha = 0.4f), modifier = Modifier.size(14.dp)) {}
            }
        }
    }
}

/** Nombres legibles de la paleta fija, para lectores de pantalla. */
private val COLOR_NAMES = listOf(
    "Verde bosque",
    "Azul",
    "Violeta",
    "Terracota",
    "Verde azulado",
    "Ámbar profundo",
    "Índigo apagado",
    "Frambuesa",
    "Azul acero",
    "Oliva",
)

private fun colorNameFor(hex: String): String {
    val index = ACCOUNT_PALETTE.indexOf(hex)
    return COLOR_NAMES.getOrElse(index) { "Color " + hex }
}
