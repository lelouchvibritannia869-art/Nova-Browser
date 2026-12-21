package com.nova.browser.engine

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import org.torproject.jni.TorService
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** Owns Guest Tor service binding and verified bootstrap; it never owns Gecko navigation. */
internal class GuestTorServiceController(
    private val context: Context,
    private val worker: Executor,
    private val isClosing: () -> Boolean,
    private val isRuntimeStarted: () -> Boolean,
    private val onVerifiedReady: (VerifiedGuestTorExit) -> Unit,
    private val onTorLost: (String) -> Unit,
    private val onFailure: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var currentService: TorService? = null
    @Volatile private var bindingGeneration = 0L
    @Volatile private var bound = false
    private var started = false
    private var receiverRegistered = false
    private var statusReceiver: BroadcastReceiver? = null
    private var connection: ServiceConnection? = null

    val service: TorService? get() = currentService
    val isBound: Boolean get() = bound
    val isReady: Boolean get() = IsolatedGeckoProcessState.torReady

    @Synchronized
    fun start() {
        if (started || isClosing()) return
        started = true
        val generation = ++bindingGeneration
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!started || generation != bindingGeneration || isClosing()) return
                val status = intent.getStringExtra(TorService.EXTRA_STATUS)
                val wasReady = IsolatedGeckoProcessState.torReady
                val nowReady = status == TorService.STATUS_ON
                IsolatedGeckoProcessState.torReady = nowReady
                if (wasReady && !nowReady) onTorLost("Tor service status changed to $status")
            }
        }
        statusReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(TorService.ACTION_STATUS), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        } catch (error: RuntimeException) {
            fail("Could not register the embedded Tor status receiver.", error, generation)
            return
        }

        val nextConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (!started || connection !== this || isClosing()) return
                val connectedService = (binder as? TorService.LocalBinder)?.service
                if (connectedService == null) {
                    fail("Could not bind Guardian Project TorService.", expectedGeneration = bindingGeneration)
                    return
                }
                currentService = connectedService
                val connectionGeneration = bindingGeneration
                worker.execute {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
                    var port = 0
                    while (!isClosing() && connectionGeneration == bindingGeneration && System.nanoTime() < deadline) {
                        if (isReady) {
                            port = connectedService.socksPort
                            if (port in 1..65_535) break
                        }
                        try {
                            Thread.sleep(500)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@execute
                        }
                    }
                    val verified = port in 1..65_535 && !isClosing() &&
                        connectionGeneration == bindingGeneration && TorProxyAvailability.verifiesTorExit(port, 20_000)
                    mainHandler.post {
                        if (isClosing() || connectionGeneration != bindingGeneration ||
                            currentService !== connectedService || !isReady) return@post
                        if (verified && connectedService.socksPort == port) onVerifiedReady(VerifiedGuestTorExit(port))
                        else fail("Tor could not establish a verified Tor exit.", expectedGeneration = connectionGeneration)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                handleDisconnect("Tor service disconnected")
            }

            override fun onBindingDied(name: ComponentName?) {
                handleDisconnect("Tor service binding died")
            }

            override fun onNullBinding(name: ComponentName?) {
                handleDisconnect("Tor service returned an empty binder")
            }

            private fun handleDisconnect(reason: String) {
                if (!started || connection !== this || isClosing()) return
                bindingGeneration += 1L
                currentService = null
                IsolatedGeckoProcessState.torReady = false
                mainHandler.post {
                    if (isClosing() || !started) return@post
                    if (isRuntimeStarted()) onTorLost(reason)
                    else onFailure("$reason during Guest startup.")
                }
            }
        }
        connection = nextConnection
        bound = runCatching {
            context.bindService(Intent(context, TorService::class.java), nextConnection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) fail("Android could not start the embedded Tor daemon.", expectedGeneration = generation)
    }

    @Synchronized
    fun stop() {
        val shouldStopService = started || bound || currentService != null
        started = false
        bindingGeneration += 1L
        IsolatedGeckoProcessState.torReady = false
        currentService = null
        connection?.let { serviceConnection ->
            if (bound) runCatching { context.unbindService(serviceConnection) }
        }
        bound = false
        connection = null
        statusReceiver?.let { receiver ->
            if (receiverRegistered) runCatching { context.unregisterReceiver(receiver) }
        }
        statusReceiver = null
        receiverRegistered = false
        if (shouldStopService) runCatching { context.stopService(Intent(context, TorService::class.java)) }
    }

    fun close() = stop()

    private fun fail(message: String, error: Throwable? = null, expectedGeneration: Long? = null) {
        if (error != null) android.util.Log.e("NovaGuestTor", message, error)
        mainHandler.post {
            val isCurrent = expectedGeneration == null || (started && bindingGeneration == expectedGeneration)
            if (!isClosing() && isCurrent) onFailure(message)
        }
    }
}
