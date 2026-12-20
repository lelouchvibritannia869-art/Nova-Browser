package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiConversationAttachmentPolicyTest {
    @Test fun onlyTheLatestMessageCanCarryImagesIntoARequest() {
        val old = AiMessage("user", "first", createdAt = 1L)
        val latest = AiMessage("user", "follow-up", createdAt = 2L)
        val image = AiAttachment("image/jpeg", "aGVsbG8=", "photo.jpg")
        val result = attachCurrentRequestAttachments(listOf(old, latest), mapOf(1L to listOf(image), 2L to listOf(image)))
        assertTrue(result.first().attachments.isEmpty())
        assertEquals(listOf(image), result.last().attachments)
    }

    @Test fun textOnlyFollowUpDoesNotResendAnOlderImage() {
        val previous = AiMessage("user", "look at this", createdAt = 1L)
        val latest = AiMessage("user", "what about this?", createdAt = 2L)
        val image = AiAttachment("image/jpeg", "aGVsbG8=", "photo.jpg")
        val result = attachCurrentRequestAttachments(listOf(previous, latest), mapOf(1L to listOf(image)))
        assertTrue(result.all { it.attachments.isEmpty() })
    }

    @Test fun currentMessageAttachmentRemainsAvailableForRetry() {
        val latest = AiMessage("user", "describe this", createdAt = 3L)
        val image = AiAttachment("image/jpeg", "aGVsbG8=", "photo.jpg")
        repeat(2) {
            assertEquals(listOf(image), attachCurrentRequestAttachments(listOf(latest), mapOf(3L to listOf(image))).single().attachments)
        }
    }
}
