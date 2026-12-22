package sh.ory.oryclient.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ProjectScopeTest {

    @Test
    fun differentProjectsGetDifferentScopes() {
        val pairs = listOf(
            "https://alpha.projects.oryapis.com" to "https://beta.projects.oryapis.com",
            "https://auth.acme.com/tenant-a" to "https://auth.acme.com/tenant-b",
            "https://auth.acme.com" to "https://auth.acme.com:8443",
            "http://auth.acme.com" to "https://auth.acme.com",
            "https://auth.acme.com/tenant%2Fa" to "https://auth.acme.com/tenant/a",
        )

        for ((first, second) in pairs) {
            assertNotEquals(ProjectScope.of(first), ProjectScope.of(second), "$first vs $second")
        }
    }

    @Test
    fun spellingsOfOneProjectUrlShareAScope() {
        val expected = ProjectScope.of("https://auth.acme.com/kratos")
        val spellings = listOf(
            "https://Auth.Acme.com/kratos/",
            "https://auth.acme.com:443/kratos",
            "https://auth.acme.com/kratos?flow=1#top",
            "https://user:secret@auth.acme.com/kratos",
        )

        for (spelling in spellings) {
            assertEquals(expected, ProjectScope.of(spelling), spelling)
        }
    }

    @Test
    fun scopeIsSafeAsAPreferencesFileName() {
        val scope = ProjectScope.of("https://auth.acme.com/a/b")

        assertTrue(scope.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun invalidUrlIsRejected() {
        assertFailsWith<IllegalArgumentException> { ProjectScope.of("not a url") }
    }
}
