package android.content

import app.mikeneko.desktop.Desktop
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

interface SharedPreferences {
    fun getString(key: String, defValue: String?): String?
    fun getStringSet(key: String, defValues: Set<String>?): Set<String>?
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun contains(key: String): Boolean
    val all: Map<String, *>
    fun edit(): Editor
    fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener)
    fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener)

    fun interface OnSharedPreferenceChangeListener {
        fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?)
    }

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putStringSet(key: String, values: Set<String>?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun commit(): Boolean
        fun apply()
    }
}

/**
 * Les préférences de l'appli sur Linux : un fichier JSON par nom (`~/.local/share/MikeTune/prefs/<nom>.json`),
 * gardé en mémoire, réécrit en arrière-plan à chaque modification.
 */
object DesktopPreferences {
    private val open = ConcurrentHashMap<String, Prefs>()
    // Fil « daemon » (une erreur au lancement ne bloque pas la JVM) : ce qui reste à écrire l'est à l'arrêt
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "prefs").apply { isDaemon = true } }
        .also { Runtime.getRuntime().addShutdownHook(Thread { flush() }) }
    private val dir get() = File(Desktop.dataDir, "prefs").apply { mkdirs() }

    fun get(name: String): SharedPreferences = open.getOrPut(name) { Prefs(name, load(File(dir, "$name.json"))) }

    fun delete(name: String): Boolean {
        open.remove(name)
        return File(dir, "$name.json").delete()
    }

    /** Attend que tout soit écrit (en quittant). */
    fun flush() {
        runCatching { writer.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS) }
    }

    private fun load(file: File): MutableMap<String, Any> {
        val out = HashMap<String, Any>()
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return out
        for (key in o.keys()) {
            val v = o.getJSONObject(key)
            out[key] = when (v.getString("t")) {
                "s" -> v.getString("v")
                "i" -> v.getInt("v")
                "l" -> v.getLong("v")
                "f" -> v.getDouble("v").toFloat()
                "b" -> v.getBoolean("v")
                "set" -> v.getJSONArray("v").let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }
                else -> continue
            }
        }
        return out
    }

    private fun save(name: String, values: Map<String, Any>) {
        val o = JSONObject()
        values.forEach { (k, v) ->
            val (t, json) = when (v) {
                is String -> "s" to v
                is Int -> "i" to v
                is Long -> "l" to v
                is Float -> "f" to v.toDouble()
                is Boolean -> "b" to v
                is Set<*> -> "set" to JSONArray(v.toList())
                else -> return@forEach
            }
            o.put(k, JSONObject().put("t", t).put("v", json))
        }
        val file = File(dir, "$name.json")
        val tmp = File(dir, "$name.json.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }

    private class Prefs(val name: String, val values: MutableMap<String, Any>) : SharedPreferences {
        private val listeners = java.util.concurrent.CopyOnWriteArrayList<SharedPreferences.OnSharedPreferenceChangeListener>()

        @Synchronized private fun <T> read(key: String, def: T): T {
            @Suppress("UNCHECKED_CAST")
            return (values[key] as? T) ?: def
        }

        override fun getString(key: String, defValue: String?): String? = read(key, defValue)
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = (synchronized(this) { values[key] } as? Set<String>)?.toSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = synchronized(this) { (values[key] as? Number)?.toInt() } ?: defValue
        override fun getLong(key: String, defValue: Long): Long = synchronized(this) { (values[key] as? Number)?.toLong() } ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = synchronized(this) { (values[key] as? Number)?.toFloat() } ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = read(key, defValue)
        override fun contains(key: String): Boolean = synchronized(this) { key in values }
        override val all: Map<String, *> get() = synchronized(this) { HashMap(values) }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) { listeners += listener }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) { listeners -= listener }

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val changes = LinkedHashMap<String, Any?>()
            var clear = false
            override fun putString(key: String, value: String?) = apply { changes[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { changes[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { changes[key] = value }
            override fun putLong(key: String, value: Long) = apply { changes[key] = value }
            override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
            override fun remove(key: String) = apply { changes[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                apply()
                flush()
                return true
            }
            override fun apply() {
                val snapshot: Map<String, Any>
                synchronized(this@Prefs) {
                    if (clear) values.clear()
                    changes.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
                    snapshot = HashMap(values)
                }
                writer.execute { save(name, snapshot) }
                changes.keys.forEach { key -> listeners.forEach { it.onSharedPreferenceChanged(this@Prefs, key) } }
            }
        }
    }
}
