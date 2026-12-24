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

/**
 * Owns the Guest Tor service lifecycle and verifies a Tor exit before publishing
 * readiness. It never owns Gecko navigation or profile state.
 *
 * Service bootstrap (STATUS_ON) and verified network readiness are deliberately
 * separate: a status broadcast alone must never make Guest browsing available.
 */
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
    private val runtimeState = GuestTorRuntimeState()

    @Volatile private var currentService: TorService? = null
    @Volatile private var verifiedExit: VerifiedGuestTorExit? = null
    @Volatile private var controlCoordinator: GuestTorControlCoordinator? = null
    private val bindingGeneration = GuestTorBindingGeneration()
    @Volatile private var bound = false
    @Volatile private var started = false
    private var receiverRegistered = false
    private var statusReceiver: BroadcastReceiver? = null
    private var connection: ServiceConnection? = null

    val service: TorService? get() = currentService
    val isBound: Boolean get() = bound
    val controlSnapshot: GuestTorControlSnapshot? get() = controlCoordinator?.snapshot

    fun requestNewCircuit(onComplete: (Result<Unit>) -> Unit = {}): Boolean =
        controlCoordinator?.requestNewCircuit(onComplete) == true

    fun requestNewIdentity(
        onApplied: () -> Unit,
        onComplete: (Result<Unit>) -> Unit,
    ): Boolean = controlCoordinator?.requestNewIdentity(onApplied, onComplete) == true

    /** True only after the active SOCKS port has passed the Tor exit check. */
    val isReady: Boolean
        get() = runtimeState.phase == GuestTorRuntimePhase.READY && verifiedExit != null

    @Synchronized
    fun start() {
        if (started || isClosing() || !runtimeState.beginStart()) return
        started = true
        val generation = bindingGeneration.advance()
        verifiedExit = null

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!started || !bindingGeneration.isCurrent(generation) || isClosing()) return
                val status = intent.getStringExtra(TorService.EXTRA_STATUS)
                val wasBootstrapped = IsolatedGeckoProcessState.torBootstrapped
                val wasVerified = isReady
                val nowBootstrapped = status == TorService.STATUS_ON
                IsolatedGeckoProcessState.torBootstrapped = nowBootstrapped

                if (!nowBootstrapped && wasVerified) {
                    verifiedExit = null
                    if (runtimeState.markFailed()) {
                        onTorLost("Tor service status changed to $status")
                    }
                } else if (!nowBootstrapped && wasBootstrapped) {
                    if (runtimeState.markFailed()) {
                        onFailure("Tor stopped before a verified exit was available.")
                    }
                }
            }
        }
        statusReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(TorService.ACTION_STATUS),
                ContextCompat.RECEIVER_NOT_EXPORTED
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
                    fail("Could not bind Guardian Project TorService.", expectedGeneration = generation)
                    return
                }
                if (!runtimeState.markBootstrapping()) {
                    fail("Tor service connected in an unexpected lifecycle state.", expectedGeneration = generation)
                    return
                }

                currentService = connectedService
                val connectionGeneration = bindingGeneration.current()
                try {
                    worker.execute {
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
                        var port = 0
                        while (!isClosing() &&
                            bindingGeneration.isCurrent(connectionGeneration) &&
                            System.nanoTime() < deadline
                        ) {
                            if (IsolatedGeckoProcessState.torBootstrapped) {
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

                        if (isClosing() || !bindingGeneration.isCurrent(connectionGeneration)) return@execute
                        if (port !in 1..65_535) {
                            fail("Tor did not finish bootstrapping with a valid SOCKS port.",
                                expectedGeneration = connectionGeneration)
                            return@execute
                        }
                        val controlConnection = connectedService.getTorControlConnection()
                        if (controlConnection == null) {
                            fail("Tor control socket is unavailable; Guest Tor cannot expose verified circuit status.",
                                expectedGeneration = connectionGeneration)
                            return@execute
                        }
                        val control = GuestTorControlCoordinator(controlConnection)
                        if (!control.start()) {
                            control.close()
                            fail("Tor control protocol initialization failed; Guest browsing remains blocked.",
                                expectedGeneration = connectionGeneration)
                            return@execute
                        }
                        if (!bindingGeneration.isCurrent(connectionGeneration) || isClosing()) {
                            control.close()
                            return@execute
                        }
                        val published = synchronized(this@GuestTorServiceController) {
                            if (!started || isClosing() || !bindingGeneration.isCurrent(connectionGeneration)) {
                                false
                            } else {
                                controlCoordinator?.close()
                                controlCoordinator = control
                                true
                            }
                        }
                        if (!published) {
                            control.close()
                            return@execute
                        }
                        // Generation ownership and the state transition are atomic. A retired
                        // worker can never move a replacement binding into VERIFYING.
                        val verifying = bindingGeneration.runIfCurrent(connectionGeneration) {
                            runtimeState.beginVerification()
                        }
                        if (!verifying) {
                            synchronized(this@GuestTorServiceController) {
                                if (controlCoordinator === control) controlCoordinator = null
                            }
                            control.close()
                            return@execute
                        }

                        val socksIsolationAuthReady = TorProxyAvailability.supportsSocksUsernamePassword(port)
                        val verified = socksIsolationAuthReady && TorProxyAvailability.verifiesTorExit(port, 20_000)
                        mainHandler.post {
                            if (isClosing() || !bindingGeneration.isCurrent(connectionGeneration) ||
                                currentService !== connectedService || !IsolatedGeckoProcessState.torBootstrapped
                            ) return@post
                            // A loss event may have moved the state to FAILED while
                            // the exit probe was running. Its stale result is ignored.
                            if (runtimeState.phase != GuestTorRuntimePhase.VERIFYING) return@post

                            if (verified && connectedService.socksPort == port) {
                                val exit = VerifiedGuestTorExit(port)
                                if (runtimeState.markReady()) {
                                    verifiedExit = exit
                                    onVerifiedReady(exit)
                                }
                            } else {
                                val reason = if (!socksIsolationAuthReady) {
                                    "Tor SOCKS endpoint does not support authenticated per-site isolation."
                                } else {
                                    "Tor could not establish a verified Tor exit."
                                }
                                fail(reason, expectedGeneration = connectionGeneration)
                            }
                        }
                    }
                } catch (error: RuntimeException) {
                    fail("Could not schedule Tor bootstrap verification.", error, connectionGeneration)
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
                // Same lock as publication and stop(): a retired worker cannot publish
                // a control coordinator after this cleanup has run.
                var wasUsable = false
                var shouldNotify = false
                var disconnectGeneration = 0L
                synchronized(this@GuestTorServiceController) {
                    wasUsable = isReady || isRuntimeStarted()
                    disconnectGeneration = bindingGeneration.advance()
                    currentService = null
                    verifiedExit = null
                    controlCoordinator?.close()
                    controlCoordinator = null
                    IsolatedGeckoProcessState.torBootstrapped = false
                    shouldNotify = runtimeState.markFailed()
                }
                mainHandler.post {
                    if (isClosing() || !started || !shouldNotify ||
                        !bindingGeneration.isCurrent(disconnectGeneration)
                    ) return@post
                    if (wasUsable) onTorLost(reason)
                    else onFailure("$reason during Guest startup.")
                }
            }
        }

        connection = nextConnection
        bound = runCatching {
            context.bindService(Intent(context, TorService::class.java), nextConnection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) fail("Android could not bind the embedded Tor daemon.", expectedGeneration = generation)
    }

    @Synchronized
    fun stop() {
        val shouldStopService = started || bound || currentService != null
        runtimeState.beginStop()
        started = false
        bindingGeneration.advance()
        verifiedExit = null
        controlCoordinator?.close()
        controlCoordinator = null
        IsolatedGeckoProcessState.torBootstrapped = false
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
        runtimeState.markStopped()
    }

    fun close() = stop()

    private fun fail(message: String, error: Throwable? = null, expectedGeneration: Long? = null) {
        if (error != null) android.util.Log.e("NovaGuestTor", message, error)
        mainHandler.post {
            val isCurrent = expectedGeneration == null ||
                (started && bindingGeneration.isCurrent(expectedGeneration))
            if (!isClosing() && isCurrent && runtimeState.markFailed()) {
                verifiedExit = null
                IsolatedGeckoProcessState.torBootstrapped = false
                onFailure(message)
            }
        }
    }
}
