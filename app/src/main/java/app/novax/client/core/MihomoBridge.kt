package app.novax.client.core

import android.content.Context
import android.net.VpnService
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Reflection adapter for the pinned LGPL AndroidLibClashLite native Mihomo AAR. */
object MihomoBridge {
    private var api: Class<*>? = null
    private var tunCallback: Any? = null
    private var initialized = false
    private lateinit var appContext: Context

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        // AndroidLibClashLite requires gomobile context setup before Libclash.init().
        // The Go runtime is shared with the Xray AAR, so initialize its Seq context first.
        val seqClass = Class.forName("go.Seq")
        // gomobile generates setContext as package-private, not public; getMethod() cannot find it.
        seqClass.getDeclaredMethod("setContext", Context::class.java).apply {
            isAccessible = true
        }.invoke(null, appContext)
        Class.forName("libclash.AndroidPlatform")
            .getMethod("initialize", Context::class.java).invoke(null, appContext)
        api = Class.forName("libclash.Libclash")
        val resolverType = Class.forName("libclash.ContentResolver")
        val resolver = Proxy.newProxyInstance(
            resolverType.classLoader, arrayOf(resolverType),
            InvocationHandler { _, method, callArgs ->
                when (method.name) {
                    "openContent" -> {
                        val uri = Uri.parse(callArgs?.getOrNull(0)?.toString() ?: error("URI خالی است"))
                        val descriptor = appContext.contentResolver.openFileDescriptor(uri, "r")
                            ?: error("فایل قابل خواندن نیست")
                        descriptor.detachFd()
                    }
                    "toString" -> "NovaXContentResolver"
                    "hashCode" -> System.identityHashCode(this)
                    "equals" -> false
                    else -> defaultValue(method.returnType)
                }
            }
        )
        val version = appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "unknown"
        invoke("init", appContext.filesDir.resolve("mihomo").absolutePath,
            appContext.packageName + "/" + version, Build.VERSION.SDK_INT, resolver)
        initialized = true
    }

    @Synchronized
    fun startTunContext(service: VpnService) {
        val iface = Class.forName("libclash.TunInterface")
        val callback = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface),
            InvocationHandler { _, method, callArgs ->
                when (method.name) {
                    "markSocket" -> {
                        val fd = (callArgs?.getOrNull(0) as? Number)?.toInt() ?: -1
                        if (fd >= 0) service.protect(fd)
                        null
                    }
                    "querySocketUid" -> {
                        if (Build.VERSION.SDK_INT < 29) -1
                        else runCatching {
                            val protocol = (callArgs?.getOrNull(0) as Number).toInt()
                            val source = parseSocketAddress(callArgs?.getOrNull(1)?.toString().orEmpty())
                            val target = parseSocketAddress(callArgs?.getOrNull(2)?.toString().orEmpty())
                            (service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                                .getConnectionOwnerUid(protocol, source, target)
                        }.getOrDefault(-1)
                    }
                    "toString" -> "NovaXMihomoTunCallback"
                    "hashCode" -> System.identityHashCode(service)
                    "equals" -> false
                    else -> defaultValue(method.returnType)
                }
            })
        invoke("startTunContext", callback)
        tunCallback = callback
    }

    /** Capture the underlying network DNS before Android establishes the VPN interface. */
    fun notifyPhysicalDns() {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return
        val servers = manager.getLinkProperties(network)?.dnsServers.orEmpty()
            .mapNotNull { address ->
                val host = address.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                if (host.contains(':')) "[$host]:53" else "$host:53"
            }
        if (servers.isNotEmpty()) invoke("notifyDnsChanged", servers.joinToString(","))
    }

    fun loadProfile(yaml: String) {
        val directory = File(appContext.filesDir, "mihomo/profile").apply { mkdirs() }
        File(directory, "config.yaml").writeText(yaml)
        val completionType = Class.forName("libclash.Completion")
        val latch = CountDownLatch(1)
        var errorText: String? = null
        val completion = Proxy.newProxyInstance(completionType.classLoader, arrayOf(completionType),
            InvocationHandler { _, method, callArgs ->
                if (method.name.equals("complete", true)) {
                    errorText = callArgs?.getOrNull(0)?.toString().orEmpty().ifBlank { null }
                    latch.countDown()
                }
                null
            })
        invoke("load", completion, directory.absolutePath)
        check(latch.await(45, TimeUnit.SECONDS)) { "بارگذاری کانفیگ Mihomo بیش از حد طول کشید" }
        check(errorText == null) { "بارگذاری کانفیگ Mihomo ناموفق بود: $errorText" }
        // Do not report a successful import as a running engine unless the in-process API responds.
        val state = invoke("queryTunnelState")?.toString().orEmpty()
        check(state.contains("\"mode\"")) { "موتور Mihomo پس از بارگذاری آماده نشد: $state" }
    }

    fun startTun(fd: Int, ipv6: Boolean) {
        val callback = tunCallback ?: error("ابتدا callback سرویس VPN را آماده کنید")
        val gateway = if (ipv6) "10.10.14.1/30,fd10:14::1/126" else "10.10.14.1/30"
        val dns = if (ipv6) "10.10.14.2,fd10:14::2" else "10.10.14.2"
        try {
            invoke("startTun", fd, "system", gateway, "10.10.14.2", dns, callback)
        } finally {
            // The core duplicates the descriptor and takes ownership of that duplicate.
            runCatching { android.os.ParcelFileDescriptor.adoptFd(fd).close() }
        }
    }

    fun queryTrafficTotal(): Pair<Long, Long> {
        val traffic = invoke("queryTrafficTotal") ?: return 0L to 0L
        val up = readNumber(traffic, "getUpload", "upload")
        val down = readNumber(traffic, "getDownload", "download")
        return up.coerceAtLeast(0L) to down.coerceAtLeast(0L)
    }

    fun queryProxies(): String = invoke("queryProxies")?.toString().orEmpty()
    fun queryProviders(): String = invoke("queryProviders")?.toString().orEmpty()
    fun patchSelector(group: String, proxy: String): Boolean =
        invoke("patchSelector", group, proxy) as? Boolean ?: false

    @Synchronized
    fun stop() {
        if (!initialized) return
        runCatching { invoke("stopTun") }
        runCatching { invoke("reset") }
        tunCallback = null
    }

    private fun readNumber(target: Any, methodName: String, fieldName: String): Long = runCatching {
        val method = target.javaClass.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 }
        (method?.invoke(target) as? Number)?.toLong()
            ?: target.javaClass.fields.firstOrNull { it.name.equals(fieldName, true) }
                ?.get(target).let { (it as? Number)?.toLong() ?: 0L }
    }.getOrDefault(0L)

    private fun invoke(name: String, vararg callArgs: Any?): Any? {
        val type = api ?: Class.forName("libclash.Libclash").also { api = it }
        val method = type.methods.firstOrNull { it.name.equals(name, true) && it.parameterCount == callArgs.size }
            ?: error("Mihomo API method not found: $name/${callArgs.size}")
        return try { method.invoke(null, *callArgs) }
        catch (e: InvocationTargetException) {
            throw IllegalStateException(e.targetException?.message ?: "Mihomo call failed: $name", e.targetException)
        }
    }

    private fun parseSocketAddress(raw: String): InetSocketAddress {
        val value = raw.trim()
        val host: String
        val port: Int
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            require(end > 0) { "آدرس IPv6 نامعتبر است" }
            host = value.substring(1, end)
            port = value.substring(end + 2).toInt()
        } else {
            host = value.substringBeforeLast(':')
            port = value.substringAfterLast(':').toInt()
        }
        return InetSocketAddress(host, port)
    }

    private fun defaultValue(type: Class<*>): Any? = when (type) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        java.lang.Short.TYPE -> 0.toShort()
        java.lang.Byte.TYPE -> 0.toByte()
        else -> null
    }
}
