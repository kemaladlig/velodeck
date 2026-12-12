package com.velodeck.app

import com.velodeck.app.features.keyboardCharacterText
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteKeyboardTest {

    @Test
    fun turkishQKeyboardUsesTurkishUppercaseMappings() {
        assertEquals("İ", keyboardCharacterText('i', uppercase = true))
        assertEquals("I", keyboardCharacterText('ı', uppercase = true))
        assertEquals("Ş", keyboardCharacterText('ş', uppercase = true))
        assertEquals("Ğ", keyboardCharacterText('ğ', uppercase = true))
        assertEquals("ö", keyboardCharacterText('ö', uppercase = false))
    }
}
