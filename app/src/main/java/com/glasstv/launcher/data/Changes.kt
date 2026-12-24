package com.glasstv.launcher.data

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Says when something the home screen shows has changed: once for each turn of
 * the main thread, however much changed in it.
 */
object Changes {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var told = false

    fun listen(l: () -> Unit) { listeners += l }
    fun stop(l: () -> Unit) { listeners -= l }

    fun tell() {
        if (told) return
        told = true
        main.post { told = false; listeners.forEach { it() } }
    }
}

/** A value that says so when it's a different one. */
class Told<T>(@Volatile private var value: T) : ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        if (this.value == value) return
        this.value = value
        Changes.tell()
    }
}

fun <T> told(value: T) = Told(value)
