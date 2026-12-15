package dev.tubolsillo.app.core.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class UndoRunnerTest {

    @Test
    fun `ejecuta el bloque en un scope propio aunque quien llama no espere`() = runBlocking {
        val runner = UndoRunner()
        val done = CompletableDeferred<Int>()
        runner.run { done.complete(7) }
        assertEquals(7, withTimeout(5_000) { done.await() })
    }

    @Test
    fun `un error en el bloque no rompe el runner`() = runBlocking {
        val runner = UndoRunner()
        val done = CompletableDeferred<Unit>()
        runner.run { error("fallo") }
        runner.run { done.complete(Unit) }
        withTimeout(5_000) { done.await() }
    }
}
