package com.wangzan101.mika.setup.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnboardingTest {
    private fun inputs(hasMain: Boolean = false, modelDone: Boolean = false, phoneNeeded: Boolean = true, phoneSeen: Boolean = false, paired: Boolean = false) =
        Onboarding.Inputs(hasMain, modelDone, phoneNeeded, phoneSeen, paired)

    @Test fun freshInstallGoesWelcomeModelComputerPhone() {
        val i = inputs()
        assertEquals(OnboardingStep.Welcome, Onboarding.start(i))
        assertEquals(OnboardingStep.Model, Onboarding.next(OnboardingStep.Welcome, i))
        assertEquals(OnboardingStep.Computer, Onboarding.next(OnboardingStep.Model, i))
        assertEquals(OnboardingStep.Phone, Onboarding.next(OnboardingStep.Computer, i))
        assertNull(Onboarding.next(OnboardingStep.Phone, i))
    }

    @Test fun configuredModelSkipsFirstTwoSteps() {
        assertEquals(OnboardingStep.Phone, Onboarding.start(inputs(hasMain = true)))
        assertNull(Onboarding.start(inputs(hasMain = true, phoneSeen = true)))
        assertNull(Onboarding.start(inputs(hasMain = true, phoneNeeded = false)))
    }

    @Test fun modelSetupDoneOnceIsNotRepeatedEvenIfModelsWereRemoved() {
        assertEquals(OnboardingStep.Phone, Onboarding.start(inputs(modelDone = true)))
        assertNull(Onboarding.start(inputs(modelDone = true, phoneSeen = true)))
    }

    @Test fun phoneStepSkippedWhenReadyOrSeen() {
        assertNull(Onboarding.next(OnboardingStep.Computer, inputs(phoneNeeded = false)))
        assertNull(Onboarding.next(OnboardingStep.Computer, inputs(phoneSeen = true)))
    }

    @Test fun computerStepSkippedWhenAlreadyPaired() {
        assertEquals(OnboardingStep.Phone, Onboarding.next(OnboardingStep.Model, inputs(paired = true)))
        assertNull(Onboarding.next(OnboardingStep.Model, inputs(paired = true, phoneSeen = true)))
    }

    @Test fun dotsFollowSteps() {
        assertEquals((0 until Onboarding.DOTS).toList(), OnboardingStep.entries.map(Onboarding::dot))
    }
}
