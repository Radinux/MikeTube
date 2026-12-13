@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)

package app.mikeneko.desktop.vulkan

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.internal.MainDispatcherFactory
import kotlinx.coroutines.swing.Swing

/**
 * Le fil de l'interface en mode Vulkan : celui qui tourne la boucle de la fenêtre SDL ([VulkanApp]). Tout ce qui
 * touche l'interface y passe, comme sur le fil principal d'Android : la composition, les effets, et
 * `Dispatchers.Main` (voir [MainFactory]). Une tâche postée d'ailleurs réveille la boucle ([wake]).
 */
object UiLoop : MainCoroutineDispatcher() {
    private val tasks = ConcurrentLinkedQueue<Runnable>()
    @Volatile var thread: Thread? = null
    @Volatile var wake: () -> Unit = {}

    override val immediate: MainCoroutineDispatcher = object : MainCoroutineDispatcher() {
        override val immediate get() = this
        override fun isDispatchNeeded(context: CoroutineContext) = Thread.currentThread() !== thread
        override fun dispatch(context: CoroutineContext, block: Runnable) = UiLoop.dispatch(context, block)
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.add(block)
        wake()
    }

    fun post(block: () -> Unit) = dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable(block))

    val hasTasks: Boolean get() = tasks.isNotEmpty()

    /** Lance les tâches en attente (sur le fil de l'interface). Celles postées pendant attendent le tour suivant. */
    fun drain() {
        repeat(tasks.size) { tasks.poll()?.run() ?: return }
    }

    /** Le mode Vulkan est choisi au lancement, avant le premier usage de `Dispatchers.Main`. */
    @Volatile var active = false
}

/**
 * `Dispatchers.Main` : le fil de l'interface Vulkan quand il est actif, sinon celui de Swing (Compose Desktop).
 * Déclaré dans META-INF/services ; sa priorité passe devant celle de kotlinx-coroutines-swing.
 */
class MainFactory : MainDispatcherFactory {
    override val loadPriority: Int get() = 1
    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher =
        if (UiLoop.active) UiLoop else kotlinx.coroutines.Dispatchers.Swing
}
