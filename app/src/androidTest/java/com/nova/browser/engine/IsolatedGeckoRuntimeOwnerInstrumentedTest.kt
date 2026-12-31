package com.nova.browser.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class IsolatedGeckoRuntimeOwnerInstrumentedTest {
    @Test
    fun privateAndGuestProfilesAreReleasedAndCanBeRecreated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDirectory = File(context.cacheDir, "nova-runtime-owner-${UUID.randomUUID()}")
        val owner = IsolatedGeckoRuntimeOwner(context, cacheDirectory)

        val privateResources = create(owner, guest = false, torPort = null)
        assertTrue(privateResources.profileDirectory.isDirectory)
        assertNull(privateResources.torConfigFile)
        release(owner, privateResources)
        assertFalse(privateResources.profileDirectory.exists())

        val guestResources = create(owner, guest = true, torPort = 19_050)
        val guestConfig = requireNotNull(guestResources.torConfigFile)
        assertTrue(guestResources.profileDirectory.isDirectory)
        assertTrue(guestConfig.isFile)
        assertTrue(guestConfig.length() > 0L)
        release(owner, guestResources)
        assertFalse(guestResources.profileDirectory.exists())
        assertFalse(guestConfig.exists())

        val recreated = create(owner, guest = true, torPort = 19_051)
        assertNotEquals(guestResources.profileDirectory.absolutePath, recreated.profileDirectory.absolutePath)
        release(owner, recreated)
        assertFalse(recreated.profileDirectory.exists())
        assertFalse(requireNotNull(recreated.torConfigFile).exists())
    }

    private fun create(
        owner: IsolatedGeckoRuntimeOwner,
        guest: Boolean,
        torPort: Int?
    ): IsolatedGeckoRuntimeOwner.Resources {
        var resources: IsolatedGeckoRuntimeOwner.Resources? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            resources = owner.create(
                guest = guest,
                torPort = torPort,
                secureDnsUrl = "",
                secureDnsEnabled = false,
                secureDnsStrict = false,
                globalPrivacyControl = false,
                fingerprintingProtection = guest
            )
        }
        return requireNotNull(resources)
    }

    private fun release(owner: IsolatedGeckoRuntimeOwner, resources: IsolatedGeckoRuntimeOwner.Resources) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            owner.release(resources.runtime, resources.profileDirectory, resources.torConfigFile)
        }
    }
}
