package er.codes.saltyvote.availability

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class AvailabilityCheckersTest {
    private val today = LocalDate.parse("2027-01-01")
    private val first = StubAvailabilityChecker("first")
    private val second = StubAvailabilityChecker("second")

    private fun checkers(vararg settings: Pair<String, String>): AvailabilityCheckers {
        val source = MapConfigurationPropertySource(settings.toMap())
        val properties = Binder(source).bindOrCreate("availability", AvailabilityProperties::class.java)
        return AvailabilityCheckers(listOf(first, second), properties)
    }

    @Test
    fun `the checker that recognises the link is chosen`() {
        val target = checkers().targetOf("https://second.invalid/listing/1", today)!!

        assertSame(second, target.checker)
        assertEquals("https://second.invalid/listing/1", target.target)
        assertNull(checkers().targetOf("https://other.invalid/listing/1", today))
    }

    @Test
    fun `an empty list of disabled sites disables nothing`() {
        assertEquals(listOf<AvailabilityChecker>(first, second), checkers("availability.disabled-sites" to "").enabled)
    }

    @Test
    fun `a disabled site is left out`() {
        val checkers = checkers("availability.disabled-sites" to "other, second")

        assertEquals(listOf<AvailabilityChecker>(first), checkers.enabled)
        assertNull(checkers.targetOf("https://second.invalid/listing/1", today))
    }

    @Test
    fun `nothing is left when switched off`() {
        assertEquals(emptyList(), checkers("availability.enabled" to "false").enabled)
    }
}
