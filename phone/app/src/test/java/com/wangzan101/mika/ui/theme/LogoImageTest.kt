package com.wangzan101.mika.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class LogoImageTest {
    @Test fun squareCropCentersLandscape() = assertEquals(LogoCrop(200, 0, 600), LogoImage.squareCrop(1000, 600))

    @Test fun squareCropCentersPortrait() = assertEquals(LogoCrop(0, 200, 600), LogoImage.squareCrop(600, 1000))

    @Test fun squareCropKeepsSquare() = assertEquals(LogoCrop(0, 0, 512), LogoImage.squareCrop(512, 512))
}
