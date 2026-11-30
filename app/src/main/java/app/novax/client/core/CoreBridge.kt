package app.novax.client.core

import android.content.Context
import android.system.Os
import app.novax.client.BuildConfig
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Thin reflection wrapper around 2dust/AndroidLibXrayLite (libv2ray.aar).
 * Reflection keeps the app compiling even if the AAR's exact signatures drift between releases;
 * everything that touches the core API lives in this one file.
 */
object CoreBridge {
    private var controller: Any? = null
    private var inited = false

    fun assetsDir(ctx: Context): File = File(ctx.filesDir, "xray").apply { mkdirs() }

    private fun prepareAssets(ctx: Context) {
        val sp = ctx.getSharedPreferences("novax_core", Context.MODE_PRIVATE)
        val dir = assetsDir(ctx)
        val names = ctx.assets.list("")?.filter { it.endsWith(".dat") }.orEmpty()
        val stale = sp.getInt("assets_v", -1) != BuildConfig.VERSION_CODE
        for (n in names) {
            val out = File(dir, n)
            if (stale || !out.exists()) ctx.assets.open(n).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        }
        sp.edit().putInt("assets_v", BuildConfig.VERSION_CODE).apply()
    }

    @Synchronized
    fun init(ctx: Context) {
        prepareAssets(ctx)
        if (inited) return
        val cls = try { Class.forName("libv2ray.Libv2ray") } catch (e: ClassNotFoundException) {
            throw IllegalStateException("libv2ray.aar is missing from app/libs")
        }
        cls.getMethod("initCoreEnv", String::class.java, String::class.java)
            .invoke(null, assetsDir(ctx).absolutePath, "")
        inited = true
    }

    @Synchronized
    fun start(config: String, tunFd: Int) {
        stop()
        val cls = Class.forName("libv2ray.Libv2ray")
        val cbCls = Class.forName("libv2ray.CoreCallbackHandler")
        val handler = Proxy.newProxyInstance(cbCls.classLoader, arrayOf(cbCls), InvocationHandler { _, m, _ ->
            defaultValue(m.returnType)
        })
        val factory = cls.methods.first { it.name == "newCoreController" }
        val ctl = factory.invoke(null, handler) ?: throw IllegalStateException("core controller is null")
        val start = ctl.javaClass.methods.first { it.name == "startLoop" }
        try {
            if (start.parameterTypes.size >= 2) {
                val t = start.parameterTypes[1]
                val fd: Any = if (t == java.lang.Long.TYPE) tunFd.toLong() else tunFd
                start.invoke(ctl, config, fd)
            } else {
                // Older API: core reads the tun fd from the environment.
                runCatching { Os.setenv("XRAY_TUN_FD", tunFd.toString(), true) }
                runCatching { Os.setenv("xray.tun.fd", tunFd.toString(), true) }
                start.invoke(ctl, config)
            }
        } catch (e: InvocationTargetException) {
            throw RuntimeException(e.targetException?.message ?: "core failed to start")
        }
        controller = ctl
    }

    @Synchronized
    fun stop() {
        val c = controller ?: return
        controller = null
        try { c.javaClass.methods.firstOrNull { it.name == "stopLoop" }?.invoke(c) } catch (_: Throwable) {}
    }

    fun version(): String = try {
        Class.forName("libv2ray.Libv2ray").methods.first { it.name == "checkVersionX" }.invoke(null) as String
    } catch (_: Throwable) { "n/a" }

    private fun defaultValue(t: Class<*>): Any? = when (t) {
        Long::class.javaPrimitiveType -> 0L
        Int::class.javaPrimitiveType -> 0
        Boolean::class.javaPrimitiveType -> false
        Double::class.javaPrimitiveType -> 0.0
        Float::class.javaPrimitiveType -> 0f
        Short::class.javaPrimitiveType -> 0.toShort()
        Byte::class.javaPrimitiveType -> 0.toByte()
        String::class.java -> ""
        else -> null
    }
}
