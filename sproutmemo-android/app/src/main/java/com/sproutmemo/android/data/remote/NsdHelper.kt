package com.sproutmemo.android.data.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

object NsdHelper {
    private const val TAG = "NsdHelper"
    private const val SERVICE_TYPE = "_sproutmemo._tcp."

    suspend fun discoverServer(context: Context, timeoutMs: Long = 5000): String? = withContext(Dispatchers.IO) {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            Log.e(TAG, "NsdManager not available on this device")
            return@withContext null
        }

        val deferredResult = CompletableDeferred<String?>()
        val isResolving = AtomicBoolean(false)
        val isCompleted = AtomicBoolean(false)
        var discoveryListener: NsdManager.DiscoveryListener? = null

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.d(TAG, "mDNS Discovery started for: $regType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "mDNS Service found: ${serviceInfo.serviceName}, type: ${serviceInfo.serviceType}")
                val type = serviceInfo.serviceType.orEmpty()
                val name = serviceInfo.serviceName.orEmpty()

                if (type.contains("_sproutmemo._tcp", ignoreCase = true) ||
                    name.contains("SproutMemo", ignoreCase = true)
                ) {
                    if (!isCompleted.get() && isResolving.compareAndSet(false, true)) {
                        resolveService(nsdManager, context, serviceInfo, onResolved = { url ->
                            if (isCompleted.compareAndSet(false, true)) {
                                deferredResult.complete(url)
                            }
                        }, onFailed = {
                            isResolving.set(false)
                        })
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "mDNS Service lost: ${serviceInfo.serviceName}")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "mDNS Discovery stopped: $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "mDNS Start discovery failed: Error code $errorCode")
                if (isCompleted.compareAndSet(false, true)) {
                    deferredResult.complete(null)
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "mDNS Stop discovery failed: Error code $errorCode")
            }
        }
        discoveryListener = listener

        try {
            nsdManager.discoverServices(
                SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                listener
            )

            withTimeoutOrNull(timeoutMs) {
                deferredResult.await()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during mDNS service discovery", e)
        } finally {
            try {
                discoveryListener?.let { nsdManager.stopServiceDiscovery(it) }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to stop service discovery cleanly: ${e.message}")
            }
        }

        return@withContext if (deferredResult.isCompleted) deferredResult.getCompleted() else null
    }

    private fun resolveService(
        nsdManager: NsdManager,
        context: Context,
        serviceInfo: NsdServiceInfo,
        onResolved: (String) -> Unit,
        onFailed: () -> Unit
    ) {
        val hasResolved = AtomicBoolean(false)
        val handleResolved: (NsdServiceInfo) -> Unit = { info ->
            if (hasResolved.compareAndSet(false, true)) {
                val url = extractUrlFromServiceInfo(info)
                if (url != null) {
                    onResolved(url)
                } else {
                    onFailed()
                }
            }
        }

        try {
            @Suppress("DEPRECATION")
            nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "mDNS Resolve failed for ${service.serviceName}: code $errorCode")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        tryRegisterCallback(nsdManager, context, serviceInfo, handleResolved, onFailed)
                    } else {
                        onFailed()
                    }
                }

                override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                    handleResolved(resolvedInfo)
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "nsdManager.resolveService call threw exception", e)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                tryRegisterCallback(nsdManager, context, serviceInfo, handleResolved, onFailed)
            } else {
                onFailed()
            }
        }
    }

    private fun tryRegisterCallback(
        nsdManager: NsdManager,
        context: Context,
        serviceInfo: NsdServiceInfo,
        handleResolved: (NsdServiceInfo) -> Unit,
        onFailed: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                nsdManager.registerServiceInfoCallback(
                    serviceInfo,
                    context.mainExecutor,
                    object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            Log.e(TAG, "ServiceInfo callback registration failed: $errorCode")
                            onFailed()
                        }

                        override fun onServiceUpdated(info: NsdServiceInfo) {
                            handleResolved(info)
                            try {
                                nsdManager.unregisterServiceInfoCallback(this)
                            } catch (_: Exception) {}
                        }

                        override fun onServiceLost() {
                            onFailed()
                        }

                        override fun onServiceInfoCallbackUnregistered() {}
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to register ServiceInfoCallback", e)
                onFailed()
            }
        }
    }

    private fun extractUrlFromServiceInfo(resolvedInfo: NsdServiceInfo): String? {
        val hostAddress = resolvedInfo.host?.hostAddress
        val port = resolvedInfo.port

        var finalHost = hostAddress
        var finalPort = port

        val attributes = resolvedInfo.attributes
        if (!attributes.isNullOrEmpty()) {
            attributes["host"]?.let { bytes ->
                val txtHost = String(bytes, Charsets.UTF_8).trim()
                if (txtHost.isNotEmpty()) {
                    finalHost = txtHost
                }
            }
            attributes["mappedPort"]?.let { bytes ->
                val txtPort = String(bytes, Charsets.UTF_8).trim().toIntOrNull()
                if (txtPort != null && txtPort > 0) {
                    finalPort = txtPort
                }
            }
        }

        if (finalHost.isNullOrBlank() || finalPort <= 0) {
            return null
        }

        if (finalHost!!.contains("%")) {
            finalHost = finalHost!!.substringBefore("%")
        }

        val baseUrl = "http://$finalHost:$finalPort"
        Log.i(TAG, "Successfully resolved SproutMemo server at: $baseUrl")
        return baseUrl
    }
}
