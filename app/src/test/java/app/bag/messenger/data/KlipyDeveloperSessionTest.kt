package app.bag.messenger.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KlipyDeveloperSessionTest {
    private fun response() = JSONObject().put("key","synthetic-key-1234").put("session","a".repeat(64))
        .put("accounts",JSONArray(listOf("owner_test","friend_test")))
    @Test fun credentialsNotInDiagnosticString() {
        val s = KlipyDeveloperSession.parse(response())!!
        assertEquals(listOf("owner_test","friend_test"),s.accounts)
        assertFalse(s.toString().contains(s.key))
        assertFalse(s.toString().contains(s.session))
    }
    @Test fun rejectsErrorsAndMalformedFields() {
        assertNull(KlipyDeveloperSession.parse(response().put("reason","unavailable")))
        assertNull(KlipyDeveloperSession.parse(response().put("key","bad key")))
        assertNull(KlipyDeveloperSession.parse(response().put("session","bad")))
        assertNull(KlipyDeveloperSession.parse(response().put("accounts",JSONArray(listOf("owner_test","owner_test")))))
        assertNull(KlipyDeveloperSession.parse(response().put("accounts",JSONArray((0..10).map{"id_test_$it"}))))
    }
}
