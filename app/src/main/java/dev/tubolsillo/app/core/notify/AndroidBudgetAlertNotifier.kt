package dev.tubolsillo.app.core.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.tubolsillo.app.MainActivity
import dev.tubolsillo.app.domain.reminders.BudgetAlert

/**
 * Aviso local de presupuesto. Canal "Presupuestos" con importancia por
 * defecto, creado una sola vez; al tocarlo abre Inicio en la pestaña
 * "Presupuestos".
 *
 * VISIBILITY_PRIVATE oculta el detalle en la pantalla de bloqueo y muestra una
 * versión pública genérica. Alcanza también con el bloqueo de la app activo:
 * no hace falta VISIBILITY_SECRET.
 */
class AndroidBudgetAlertNotifier(
    private val context: Context,
) : BudgetAlertNotifier {

    private val manager: NotificationManager by lazy {
        context.getSystemService(NotificationManager::class.java)
    }

    // createNotificationChannel es idempotente; se ejecuta una sola vez por proceso.
    private val channelReady: Boolean by lazy {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Presupuestos", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Categorías que se acercan o superan su límite mensual"
            }
        )
        true
    }

    override fun notifyBudget(alert: BudgetAlert): Boolean {
        if (!channelReady) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        // El usuario puede bloquear el canal puntual desde Ajustes.
        if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return false
        }

        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_BUDGETS, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        val pending = PendingIntent.getActivity(
            context,
            alert.key.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Tienes un aviso de presupuesto")
            .setContentText("Abre TuBolsillo para verlo")
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(alert.title)
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(alert.key.hashCode(), notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private companion object {
        const val CHANNEL_ID = "presupuestos"
    }
}
