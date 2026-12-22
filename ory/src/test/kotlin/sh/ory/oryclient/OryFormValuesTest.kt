package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import sh.ory.oryclient.support.Sample

class OryFormValuesTest {

    @Test
    fun `with returns new values and leaves the receiver unchanged`() {
        // Given values seeded from a flow
        val seeded = Sample.flow().makeValues()

        // When a field is set
        val edited = seeded.with(OryFieldName.Identifier, "user@example.com")

        // Then only the copy has the value
        assertEquals("user@example.com", edited[OryFieldName.Identifier])
        assertEquals("", seeded[OryFieldName.Identifier])
    }

    @Test
    fun `setting a field by input field and by name is the same`() {
        val field = Sample.inputField(OryFieldName.Password, kind = OryInputField.Kind.Password)

        assertEquals(
            OryFormValues().with(field, "secret"),
            OryFormValues().with(OryFieldName.Password, "secret"),
        )
    }

    @Test
    fun `values are equal when they hold the same entries in any order`() {
        val first = OryFormValues().with(OryFieldName.Identifier, "a").with(OryFieldName.Password, "b")
        val second = OryFormValues().with(OryFieldName.Password, "b").with(OryFieldName.Identifier, "a")

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertNotEquals(first, first.with(OryFieldName.Password, "c"))
    }

    @Test
    fun `toString lists field names but not what the user typed`() {
        val text = OryFormValues().with(OryFieldName.Password, "s3cret").toString()

        assertFalse("s3cret" in text)
    }
}
