package dev.tubolsillo.app.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.ui.components.EmptyState
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupRow
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Cuentas archivadas: vuelven a Inicio sin perder sus movimientos. */
@Composable
fun ArchivedAccountsScreen(onBack: () -> Unit) {
    val accountRepository: AccountRepository = koinInject()
    val accounts by accountRepository.observeAll().collectAsState(initial = emptyList())
    val archived = remember(accounts) { accounts.filter { !it.isActive } }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    IOSScreen(title = "Cuentas archivadas", onBack = onBack) {
        if (archived.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    title = "No hay cuentas archivadas",
                    text = "Cuando archives una cuenta aparecerá aquí para que puedas restaurarla.",
                )
            }
        } else {
            item(key = "list-h") { GroupHeader("Archivadas") }
            item(key = "list") {
                GroupedGroup {
                    archived.forEachIndexed { index, account ->
                        if (index > 0) GroupSeparator()
                        GroupRow(
                            content = {
                                Text(
                                    text = account.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                )
                                Text(
                                    text = Institution.fromKey(account.institution).displayName +
                                        " · " + AccountKind.fromKey(account.kind).displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            },
                            trailing = {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            accountRepository.unarchive(account.id)
                                            snackbar?.show("Cuenta restaurada")
                                        }
                                    },
                                ) { Text("Restaurar") }
                            },
                        )
                    }
                }
            }
        }
    }
}
