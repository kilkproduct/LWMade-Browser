package com.lwmade.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UploadPolicyTest {

    @Test
    fun noRestrictionOffersEverySanitizableType() {
        assertEquals(listOf("image/jpeg", "image/png", "image/webp"), UploadPolicy.offeredTypes(emptyList()))
    }

    @Test
    fun imageWildcardsAndAnyTypeOfferBoth() {
        assertEquals(listOf("image/jpeg", "image/png", "image/webp"), UploadPolicy.offeredTypes(listOf("image/*")))
        assertEquals(listOf("image/jpeg", "image/png", "image/webp"), UploadPolicy.offeredTypes(listOf("*/*")))
    }

    @Test
    fun specificTypesAndExtensionsAreMapped() {
        assertEquals(listOf("image/png"), UploadPolicy.offeredTypes(listOf(".PNG")))
        assertEquals(listOf("image/jpeg"), UploadPolicy.offeredTypes(listOf("image/jpg", ".jpeg")))
    }

    @Test
    fun webpIsOfferedWhenAskedFor() {
        assertEquals(listOf("image/webp"), UploadPolicy.offeredTypes(listOf("image/webp")))
        assertEquals(listOf("image/webp"), UploadPolicy.offeredTypes(listOf(".webp")))
    }

    @Test
    fun unsanitizableTypesAreIgnoredWhenMixedWithSupportedOnes() {
        assertEquals(listOf("image/png"), UploadPolicy.offeredTypes(listOf("application/pdf", "image/png")))
    }

    @Test
    fun pageAskingOnlyForUnsupportedTypesGetsNoPicker() {
        assertNull(UploadPolicy.offeredTypes(listOf("application/pdf")))
        assertNull(UploadPolicy.offeredTypes(listOf("video/*", "audio/mpeg")))
    }
}
