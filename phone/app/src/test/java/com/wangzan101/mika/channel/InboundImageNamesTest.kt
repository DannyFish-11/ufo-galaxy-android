package com.wangzan101.mika.channel

import org.junit.Assert.*
import org.junit.Test

class InboundImageNamesTest {
    @Test fun knownFilenameExtensionWinsOverTheContentType() {
        assertEquals("jpg", inboundImageExtension("image/jpeg", "IMG_4032.jpg"))
        assertEquals("gif", inboundImageExtension(null, "photo.GIF"))
        assertEquals("webp", inboundImageExtension("application/octet-stream", "shot.webp"))
    }

    @Test fun contentTypeIsUsedWhenTheFilenameDoesNotSay() {
        assertEquals("heic", inboundImageExtension("image/heic", "photo.bin"))
        assertEquals("jpeg", inboundImageExtension("image/jpeg", "photo"))
        assertEquals("jpg", inboundImageExtension("application/pdf", "photo.pdf"))
        assertEquals("jpg", inboundImageExtension(null, "photo"))
    }

    @Test fun extensionIsSwappedAndAppendedWhenMissing() {
        assertEquals("discord_1_anim.png", withInboundExtension("discord_1_anim.gif", "png"))
        assertEquals("discord_1_img.jpg", withInboundExtension("discord_1_img", "jpg"))
    }
}
