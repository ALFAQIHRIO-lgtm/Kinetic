package com.kineticcar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDeliveryPolicyTest {
    @Test
    fun acceptsAllThreeDeliveryModes() {
        assertEquals(NotificationDeliveryPolicy.VISUAL_SOUND,
            NotificationDeliveryPolicy.normalize("visual_sound"))
        assertEquals(NotificationDeliveryPolicy.VISUAL_SILENT,
            NotificationDeliveryPolicy.normalize("visual_silent"))
        assertEquals(NotificationDeliveryPolicy.SOUND_ONLY,
            NotificationDeliveryPolicy.normalize("sound_only"))
    }

    @Test
    fun defaultsUnknownOrMissingModesToAudibleVisual() {
        assertEquals(NotificationDeliveryPolicy.VISUAL_SOUND, NotificationDeliveryPolicy.normalize(null))
        assertEquals(NotificationDeliveryPolicy.VISUAL_SOUND, NotificationDeliveryPolicy.normalize("invalid"))
    }

    @Test
    fun visualVisibilityMatchesSelectedMode() {
        assertTrue(NotificationDeliveryPolicy.showVisual(NotificationDeliveryPolicy.VISUAL_SOUND))
        assertTrue(NotificationDeliveryPolicy.showVisual(NotificationDeliveryPolicy.VISUAL_SILENT))
        assertFalse(NotificationDeliveryPolicy.showVisual(NotificationDeliveryPolicy.SOUND_ONLY))
    }

    @Test
    fun soundOnlyPlaybackIsExclusiveToSoundOnlyMode() {
        assertFalse(NotificationDeliveryPolicy.playSoundOnly(NotificationDeliveryPolicy.VISUAL_SOUND))
        assertFalse(NotificationDeliveryPolicy.playSoundOnly(NotificationDeliveryPolicy.VISUAL_SILENT))
        assertTrue(NotificationDeliveryPolicy.playSoundOnly(NotificationDeliveryPolicy.SOUND_ONLY))
    }
}
