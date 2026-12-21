package com.nova.browser.engine

import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/** Applies Nova's shared Gecko runtime privacy and secure-DNS settings. */
internal object GeckoRuntimeSettingsConfigurator {
    fun apply(
        runtime: GeckoRuntime,
        secureDnsUrl: String,
        secureDnsEnabled: Boolean,
        secureDnsStrict: Boolean,
        globalPrivacyControl: Boolean,
        fingerprintingProtection: Boolean,
        disableSecureDns: Boolean = false,
        forceFingerprintingProtection: Boolean = false
    ) {
        if (disableSecureDns) {
            runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
        } else {
            runtime.settings.setTrustedRecursiveResolverUri(secureDnsUrl)
            runtime.settings.setTrustedRecursiveResolverMode(
                if (!secureDnsEnabled) GeckoRuntimeSettings.TRR_MODE_OFF
                else if (secureDnsStrict) GeckoRuntimeSettings.TRR_MODE_ONLY
                else GeckoRuntimeSettings.TRR_MODE_FIRST
            )
        }
        runtime.settings.setGlobalPrivacyControl(globalPrivacyControl)
        runtime.settings.setFingerprintingProtection(fingerprintingProtection || forceFingerprintingProtection)
        runtime.settings.setFingerprintingProtectionPrivateBrowsing(true)
    }
}
