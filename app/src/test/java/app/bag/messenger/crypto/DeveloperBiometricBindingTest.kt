package app.bag.messenger.crypto

import org.junit.Assert.*
import org.junit.Test

class DeveloperBiometricBindingTest {
    @Test fun separatesAccountDeviceAndServer() {
        val original = DeveloperBiometricBinding.from("fixture_owner", "fixture_device", "fixture_public", "wss://fixture.invalid")
        assertNotNull(original)
        assertEquals(64, original!!.length)
        assertEquals(original, DeveloperBiometricBinding.from("fixture_owner", "fixture_device", "fixture_public", "wss://fixture.invalid"))
        assertNotEquals(original, DeveloperBiometricBinding.from("fixture_other", "fixture_device", "fixture_public", "wss://fixture.invalid"))
        assertNotEquals(original, DeveloperBiometricBinding.from("fixture_owner", "fixture_new_device", "fixture_public", "wss://fixture.invalid"))
        assertNotEquals(original, DeveloperBiometricBinding.from("fixture_owner", "fixture_device", "fixture_other_public", "wss://fixture.invalid"))
        assertNotEquals(original, DeveloperBiometricBinding.from("fixture_owner", "fixture_device", "fixture_public", "wss://different.invalid"))
    }
    @Test fun rejectsMissingIdentityAndPreventsConcatenationAmbiguities() {
        assertNull(DeveloperBiometricBinding.from("", "fixture", "fixture", "fixture"))
        assertNull(DeveloperBiometricBinding.from("fixture", "", "fixture", "fixture"))
        assertNull(DeveloperBiometricBinding.from("fixture", "fixture", "", "fixture"))
        assertNull(DeveloperBiometricBinding.from("fixture", "fixture", "fixture", ""))
        assertNotEquals(DeveloperBiometricBinding.from("ab", "c", "d", "e"),
            DeveloperBiometricBinding.from("a", "bc", "d", "e"))
    }
}
