package com.nova.browser.engine

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.io.File
import java.util.UUID

/** Owns the isolated Gecko runtime's profile and Tor configuration files. */
internal class IsolatedGeckoRuntimeOwner(
    private val context: Context,
    private val cacheDirectory: File
) {
    data class Resources(val runtime: GeckoRuntime, val profileDirectory: File, val torConfigFile: File?)

    fun create(
        guest: Boolean, torPort: Int?, secureDnsUrl: String,
        secureDnsEnabled: Boolean, secureDnsStrict: Boolean, globalPrivacyControl: Boolean,
        fingerprintingProtection: Boolean
    ): Resources {
        val builder = GeckoRuntimeSettings.Builder()
        val profileDirectory = IsolatedGeckoProfilePolicy.newProfileDirectory(cacheDirectory)
        var torConfigFile: File? = null
        var ownedRuntime: GeckoRuntime? = null
        try {
            check(profileDirectory.mkdirs() || profileDirectory.isDirectory) { "Could not create an isolated Gecko profile." }
            builder.arguments(arrayOf("-profile", profileDirectory.absolutePath))
            if (guest) {
                val socksPort = requireNotNull(torPort) { "Guest Tor SOCKS port is missing." }
                require(socksPort in 1..65_535) { "Guest Tor SOCKS port is invalid." }
                val config = File(cacheDirectory, "nova-guest-gecko-tor-${UUID.randomUUID()}.yaml")
                torConfigFile = config
                config.writeText(GeckoTorRuntimeConfig.yaml(socksPort))
                check(config.isFile && config.length() > 0L) { "Guest Tor configuration is missing or empty." }
                builder.configFilePath(config.absolutePath)
            } else builder.configFilePath("")

            val runtime = GeckoRuntime.create(context, builder.build())
            ownedRuntime = runtime
            GeckoRuntimeSettingsConfigurator.apply(
                runtime = runtime,
                secureDnsUrl = secureDnsUrl,
                secureDnsEnabled = secureDnsEnabled,
                secureDnsStrict = secureDnsStrict,
                globalPrivacyControl = globalPrivacyControl,
                fingerprintingProtection = fingerprintingProtection,
                disableSecureDns = guest,
                forceFingerprintingProtection = guest
            )
            return Resources(runtime, profileDirectory, torConfigFile)
        } catch (error: Throwable) {
            // Never remove a profile while its runtime may still be using it. If shutdown
            // itself fails, retain the files rather than risking profile corruption.
            val runtimeStopped = if (ownedRuntime == null) {
                true
            } else {
                try {
                    ownedRuntime.shutdown()
                    true
                } catch (shutdownError: Throwable) {
                    error.addSuppressed(shutdownError)
                    false
                }
            }
            if (runtimeStopped) {
                torConfigFile?.let { runCatching { it.delete() } }
                runCatching { profileDirectory.deleteRecursively() }
            }
            throw error
        }
    }

    fun release(runtime: GeckoRuntime?, profileDirectory: File?, torConfigFile: File?) {
        // GeckoRuntime.shutdown() must happen before deleting its profile/config. Do not
        // swallow a shutdown failure and then erase files that the runtime may still use.
        runtime?.shutdown()
        torConfigFile?.let { it.delete() }
        profileDirectory?.let { it.deleteRecursively() }
    }
}
