package dev.tubolsillo.app.smoke

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/**
 * Runner de los tests instrumentados: reemplaza la Application de producción
 * por una que no toca la base del usuario. El arranque real abre la base
 * cifrada en `filesDir`; aquí se usa Room en memoria y un DataStore aparte.
 */
class TubolsilloTestRunner : AndroidJUnitRunner() {
    override fun newApplication(
        cl: ClassLoader?,
        className: String?,
        context: Context?,
    ): Application {
        // La clase de test vive en el APK de androidTest: se instancia con el
        // classloader del runner, no con el de la app de producción.
        val loader = javaClass.classLoader ?: cl
        return super.newApplication(loader, TubolsilloTestApp::class.java.name, context)
    }
}
